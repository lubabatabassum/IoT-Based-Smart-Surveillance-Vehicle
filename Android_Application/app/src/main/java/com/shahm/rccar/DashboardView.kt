package com.shahm.rccar

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*

/** Native dashboard: the driving pad stays outside the scrolling camera/sensor area. */
class DashboardView(
    private val activity: Activity,
    onConnect: () -> Unit,
    onCameraSetup: () -> Unit,
    onCameraRetry: () -> Unit,
    onCameraBrowser: () -> Unit,
    onObstacleMode: (Boolean) -> Unit,
    onMove: (String) -> Unit,
    onStop: () -> Unit,
    onSpeed: (Int) -> Unit,
    onServo: (Int) -> Unit
) : LinearLayout(activity) {
    private val ink = Color.rgb(231, 240, 245)
    private val muted = Color.rgb(140, 162, 176)
    private val accent = Color.rgb(64, 224, 191)
    private val panel = Color.rgb(18, 33, 44)
    private val line = Color.rgb(36, 57, 70)
    private val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val compact = landscape && resources.configuration.screenHeightDp < 450
    val bluetoothStatus = text("Car offline", 12f, muted).apply {
        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val controlStatus = text("Connect your car to start driving", 13f, muted).apply {
        maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val cameraStatus = text("OFFLINE", 10f, muted, true)
    val connectButton = action("Connect car", accent, Color.rgb(7, 33, 29), onConnect)
    val picture = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Live camera view"
    }
    private val cameraEmpty = text("Your view from the car\nSet up the camera to see live video", 15f, muted).apply {
        gravity = Gravity.CENTER; setLineSpacing(d(5).toFloat(), 1f)
    }
    private val values = mutableMapOf<String, TextView>()
    private val details = mutableMapOf<String, TextView>()
    private val tiles = mutableMapOf<String, LinearLayout>()
    private val enabledControls = mutableListOf<View>()
    private val motorBadge = text("STOPPED", 10f, muted, true)
    private var carConnected = false
    private var renderingMode = false
    private val obstacleSwitch = Switch(activity).apply {
        text = "Obstacle protection"; textSize = 12f; setTextColor(ink)
        isEnabled = false; isChecked = true
        thumbTintList = android.content.res.ColorStateList.valueOf(accent)
    }
    private val obstacleDetail = text("Connect car to read mode", 10f, muted)
    val speed: SeekBar
    val servo: SeekBar

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.rgb(8, 18, 26))
        setPadding(d(16), d(10), d(16), d(10))
        @Suppress("DEPRECATION")
        setOnApplyWindowInsetsListener { view, insets ->
            view.setPadding(d(16) + insets.systemWindowInsetLeft, d(8) + insets.systemWindowInsetTop,
                d(16) + insets.systemWindowInsetRight, d(8) + insets.systemWindowInsetBottom)
            insets
        }
        addView(horizontal().apply {
            addView(text("RC", 17f, accent, true).apply {
                gravity = Gravity.CENTER; background = shape(Color.rgb(19, 57, 55), 13)
            }, LayoutParams(d(42), d(42)))
            addView(vertical().apply {
                addView(text("Drive deck", 23f, ink, true))
                addView(bluetoothStatus)
            }, LayoutParams(0, -2, 1f).apply { leftMargin = d(12) })
            addView(connectButton, LayoutParams(d(112), d(44)))
        })
        addView(controlStatus, LayoutParams(-1, -2).apply { topMargin = d(8); bottomMargin = d(12) })

        val content = vertical()
        val cameraCard = vertical().apply {
            background = shape(panel, 18, line); setPadding(d(12), d(12), d(12), d(10))
        }
        cameraCard.addView(horizontal().apply {
            addView(text("CAMERA", 11f, ink, true), LayoutParams(0, -2, 1f))
            addView(cameraStatus.apply { setPadding(d(8), d(4), d(8), d(4)); background = shape(Color.rgb(27, 45, 56), 6) })
        })
        val cameraPreview = FrameLayout(activity).apply {
            background = shape(Color.rgb(6, 14, 21), 12); clipToOutline = true
            addView(cameraEmpty, FrameLayout.LayoutParams(-1, -1))
            addView(picture, FrameLayout.LayoutParams(-1, -1))
        }
        cameraCard.addView(cameraPreview, LayoutParams(-1, d(180)).apply { topMargin = d(10); bottomMargin = d(8) })
        cameraCard.addView(horizontal().apply {
            addView(action("Camera setup", Color.rgb(30, 51, 65), ink, onCameraSetup), LayoutParams(0, d(42), 1f))
            addView(action("Retry video", Color.TRANSPARENT, accent, onCameraRetry), LayoutParams(0, d(42), 1f))
            addView(action("Open in browser", Color.TRANSPARENT, accent, onCameraBrowser), LayoutParams(0, d(42), 1f))
        })
        content.addView(cameraCard)
        content.addView(horizontal().apply {
            addView(text("Around your car", 17f, ink, true), LayoutParams(0, -2, 1f))
            addView(text("LIVE SENSORS", 9f, muted, true))
        }, LayoutParams(-1, d(42)))
        listOf(listOf("us1" to "FRONT", "us2" to "REAR", "temp" to "TEMPERATURE"),
            listOf("hum" to "HUMIDITY", "gas" to "GAS LEVEL", "motor" to "MOVEMENT")).forEach { items ->
            content.addView(horizontal().apply {
                items.forEachIndexed { index, (key, title) ->
                    addView(sensorTile(key, title), LayoutParams(0, d(92), 1f).apply {
                        if (index > 0) leftMargin = d(6)
                    })
                }
            }, LayoutParams(-1, -2).apply { bottomMargin = d(6) })
        }
        content.addView(text("Video uses Wi-Fi  \u2022  Driving uses Bluetooth", 11f, muted).apply {
            gravity = Gravity.CENTER; setPadding(0, d(8), 0, d(8))
        })
        val scroll = ScrollView(activity).apply {
            addView(content); isVerticalScrollBarEnabled = true; isFillViewport = false
            clipToPadding = false
        }

        val driving = vertical().apply {
            background = shape(panel, 18, line); setPadding(d(12), d(10), d(12), d(8))
        }
        driving.addView(horizontal().apply {
            addView(text("DRIVE", 11f, ink, true), LayoutParams(0, -2, 1f)); addView(motorBadge)
        })
        driving.addView(text("Hold to move. Release to stop.", 11f, muted), LayoutParams(-1, d(21)))
        obstacleSwitch.setOnCheckedChangeListener { _, checked -> if (!renderingMode) onObstacleMode(checked) }
        driving.addView(obstacleSwitch, LayoutParams(-1, d(34)))
        driving.addView(obstacleDetail, LayoutParams(-1, -2).apply { bottomMargin = d(5) })
        fun movement(caption: String, command: String): Button {
            val control = action(caption, Color.rgb(29, 53, 66), ink) {}
            control.textSize = 13f
            control.contentDescription = "Hold to drive $caption; release to stop"
            control.isEnabled = false
            control.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.parent.requestDisallowInterceptTouchEvent(true); view.isPressed = true
                        if (view.isEnabled) onMove(command)
                    }
                    MotionEvent.ACTION_UP -> {
                        onStop(); view.isPressed = false
                        view.parent.requestDisallowInterceptTouchEvent(false); view.performClick()
                    }
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                        onStop(); view.isPressed = false; view.parent.requestDisallowInterceptTouchEvent(false)
                    }
                }
                true
            }
            enabledControls.add(control)
            return control
        }
        val smallRow = if (compact) 40 else 48
        val pad = vertical()
        fun padRow(left: View?, center: View, right: View?, height: Int) = horizontal().apply {
            listOf(left, center, right).forEachIndexed { index, child ->
                addView(child ?: View(activity), LayoutParams(0, d(height), 1f).apply {
                    if (index > 0) leftMargin = d(6)
                })
            }
        }
        pad.addView(padRow(null, movement(if (landscape) "\u2191  Forward" else "\u2191\nForward", "F"), null, smallRow))
        val stop = action("STOP", Color.rgb(198, 56, 72), Color.WHITE, onStop).apply {
            contentDescription = "Stop car immediately"; textSize = 15f
            setOnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_DOWN) onStop(); false }
        }
        pad.addView(padRow(movement(if (landscape) "\u2190  Left" else "\u2190\nLeft", "L"), stop, movement(if (landscape) "Right  \u2192" else "\u2192\nRight", "R"), if (compact) 48 else 56),
            LayoutParams(-1, -2).apply { topMargin = d(5); bottomMargin = d(5) })
        pad.addView(padRow(null, movement(if (landscape) "\u2193  Reverse" else "\u2193\nReverse", "B"), null, smallRow))
        val settings = vertical()
        if (landscape) {
            driving.addView(pad); driving.addView(settings)
        } else {
            driving.addView(horizontal().apply {
                addView(pad, LayoutParams(0, -2, 1.85f))
                addView(settings, LayoutParams(0, -2, 1f).apply { leftMargin = d(8) })
            })
        }
        speed = slider(settings, "Speed", 255, 150, { "${it * 100 / 255}%" }, onSpeed, !landscape)
        servo = slider(settings, "Camera", 180, 90, { "$it\u00b0" }, onServo, !landscape)

        if (landscape) {
            addView(horizontal().apply {
                gravity = Gravity.TOP
                addView(scroll, LayoutParams(0, -1, 1.12f))
                addView(ScrollView(activity).apply { addView(driving); isVerticalScrollBarEnabled = false },
                    LayoutParams(0, -1, 1f).apply { leftMargin = d(12) })
            }, LayoutParams(-1, 0, 1f))
        } else {
            // On short portrait screens, switch panels instead of hiding setup below the driving pad.
            content.removeView(cameraCard)
            val panels = FrameLayout(activity)
            val tabs = horizontal()
            val cameraTab = action("Camera", Color.rgb(25, 61, 61), accent) {
                cameraCard.visibility = VISIBLE; scroll.visibility = GONE
            }
            val sensorsTab = action("Sensors", Color.TRANSPARENT, ink) {
                cameraCard.visibility = GONE; scroll.visibility = VISIBLE
            }
            cameraTab.setOnClickListener {
                cameraCard.visibility = VISIBLE; scroll.visibility = GONE
                cameraTab.alpha = 1f; sensorsTab.alpha = 0.55f
            }
            sensorsTab.setOnClickListener {
                cameraCard.visibility = GONE; scroll.visibility = VISIBLE
                sensorsTab.alpha = 1f; cameraTab.alpha = 0.55f
            }
            sensorsTab.alpha = 0.55f
            tabs.addView(cameraTab, LayoutParams(0, d(36), 1f))
            tabs.addView(sensorsTab, LayoutParams(0, d(36), 1f))
            addView(tabs, LayoutParams(-1, -2).apply { bottomMargin = d(6) })
            cameraPreview.layoutParams = LayoutParams(-1, 0, 1f).apply { topMargin = d(8); bottomMargin = d(6) }
            panels.addView(cameraCard, FrameLayout.LayoutParams(-1, -1))
            panels.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            scroll.visibility = GONE
            addView(panels, LayoutParams(-1, 0, 1f))
            addView(driving, LayoutParams(-1, -2).apply { topMargin = d(10) })
        }
    }

    private fun d(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun horizontal() = LinearLayout(activity).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun vertical() = LinearLayout(activity).apply { orientation = VERTICAL }
    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color); includeFontPadding = false
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private fun shape(color: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = d(radius).toFloat(); if (border != null) setStroke(d(1), border)
    }
    private fun action(title: String, fill: Int, foreground: Int, clicked: () -> Unit) = Button(activity).apply {
        text = title; textSize = 12f; isAllCaps = false; setTextColor(foreground)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(d(6), 0, d(6), 0)
        background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), shape(Color.rgb(23, 38, 49), 12))
            addState(intArrayOf(android.R.attr.state_pressed), shape(Color.rgb(50, 114, 111), 12))
            addState(intArrayOf(), shape(fill, 12))
        }
        setOnClickListener { clicked() }
    }
    private fun sensorTile(key: String, title: String): LinearLayout = vertical().apply {
        background = shape(panel, 12, line); setPadding(d(10), d(10), d(8), d(8))
        addView(text(title, 9f, muted, true))
        val value = text("\u2014", if (key == "motor") 14f else 21f, ink, true)
        value.setAutoSizeTextTypeUniformWithConfiguration(11, if (key == "motor") 14 else 21, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        addView(value, LayoutParams(-1, 0, 1f)); value.gravity = Gravity.CENTER_VERTICAL
        val detail = text("Waiting for car", 9f, muted)
        addView(detail)
        values[key] = value; details[key] = detail; tiles[key] = this
    }
    private fun slider(parent: LinearLayout, title: String, maximum: Int, initial: Int,
                       format: (Int) -> String, changed: (Int) -> Unit, stacked: Boolean = false): SeekBar {
        val badge = text(format(initial), 12f, accent, true).apply { gravity = Gravity.END }
        val bar = SeekBar(activity).apply {
            max = maximum; progress = initial; isEnabled = false; contentDescription = title
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    badge.text = format(value); if (fromUser) changed(value)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        if (stacked) {
            parent.addView(horizontal().apply {
                addView(text(title, 11f, muted), LayoutParams(0, -2, 1f)); addView(badge)
            })
            parent.addView(bar, LayoutParams(-1, d(42)))
        } else {
            parent.addView(horizontal().apply {
                addView(text(title, 12f, muted), LayoutParams(d(53), -2))
                addView(bar, LayoutParams(0, -1, 1f)); addView(badge, LayoutParams(d(42), -2))
            }, LayoutParams(-1, d(if (compact) 35 else 40)))
        }
        enabledControls.add(bar)
        return bar
    }
    fun setDrivingEnabled(enabled: Boolean) {
        enabledControls.forEach { it.isEnabled = enabled; it.alpha = if (enabled) 1f else 0.42f }
        connectButton.text = if (carConnected) "Car options" else "Connect car"
    }
    fun setConnected(connected: Boolean) {
        carConnected = connected
        connectButton.text = if (connected) "Car options" else "Connect car"
        bluetoothStatus.setTextColor(if (connected) accent else muted)
    }
    fun showObstacleMode(confirmed: Boolean?, pending: Boolean, enabled: Boolean) {
        renderingMode = true
        obstacleSwitch.isChecked = confirmed ?: true
        obstacleSwitch.isEnabled = enabled && !pending
        renderingMode = false
        obstacleDetail.text = when {
            pending -> "Changing mode… car stopped"
            confirmed == true -> "ON · Automatic front/rear stopping"
            confirmed == false -> "OFF · Manual drive; distance checks bypassed"
            else -> "Connect car to read mode"
        }
        obstacleDetail.setTextColor(if (confirmed == false) Color.rgb(255, 176, 112) else muted)
    }
    fun showFrame() { cameraEmpty.visibility = View.GONE }
    fun clearFrame() { picture.setImageDrawable(null); cameraEmpty.visibility = View.VISIBLE }
    fun showCameraState(state: String) {
        cameraStatus.text = when {
            state.startsWith("LIVE") -> "\u2022 LIVE"
            state.startsWith("Connecting") -> "CONNECTING"
            else -> "OFFLINE"
        }
        cameraStatus.setTextColor(if (state.startsWith("LIVE")) accent else muted)
        cameraStatus.contentDescription = state
        if (state.startsWith("Camera offline")) {
            clearFrame(); cameraEmpty.textSize = 11f
            cameraEmpty.text = state.removePrefix("Camera offline · ")
        } else if (state.startsWith("Connecting")) {
            cameraEmpty.textSize = 12f
            cameraEmpty.text = state.replace(" · ", "\n")
        }
    }
    fun clearSensors(message: String = "Waiting for car") {
        values.values.forEach { it.text = "\u2014" }
        details.values.forEach { it.text = message; it.setTextColor(muted) }
        tiles.values.forEach { it.background = shape(panel, 12, line) }
        motorBadge.text = "STOPPED"
    }
    fun showTelemetry(status: Telemetry) {
        fun formatted(key: String, unit: String): String = status.number(key)?.let {
            val value = if (key == "gas") it.toInt().toString() else String.format(java.util.Locale.US, "%.1f", it.toDouble())
            "$value$unit"
        } ?: "\u2014"
        mapOf("us1" to " cm", "us2" to " cm", "temp" to "\u00b0C", "hum" to "%", "gas" to "").forEach { (key, unit) ->
            values[key]?.text = formatted(key, unit)
            details[key]?.text = if (status.number(key) == null) "Unavailable" else when (key) {
                "gas" -> "Raw sensor value"
                "temp" -> "Air temperature"
                "hum" -> "Air humidity"
                else -> "Clear"
            }
        }
        fun distance(key: String, description: String) {
            val warning = description == "OBSTACLE"
            details[key]?.text = when (description) { "OBSTACLE" -> "Obstacle nearby"; "clear" -> "Path clear"; else -> "Sensor unavailable" }
            details[key]?.setTextColor(if (warning) Color.rgb(255, 176, 112) else muted)
            tiles[key]?.background = shape(panel, 12, if (warning) Color.rgb(192, 112, 60) else line)
        }
        distance("us1", status.front); distance("us2", status.back)
        val movement = if (status.motor == "STOP") "Stopped" else status.motor.lowercase().replaceFirstChar { it.uppercase() }
        values["motor"]?.text = movement
        details["motor"]?.text = "Reported by car"
        motorBadge.text = movement.uppercase()
    }
}
