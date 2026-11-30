package com.shahm.rccar

class Telemetry private constructor(private val data: Map<String, Any?>) {
    val compatible: Boolean get() = (data["protocol"] as? Number)?.toInt() == 3 && data["firmware"] == "RC-CAR-1.2" && obstacleEnabled != null
    val obstacleEnabled: Boolean? get() = data["obstacleEnabled"] as? Boolean
    val firmware: String get() = data["firmware"] as? String ?: "unidentified firmware"
    val blockMessage: String get() = when (data["blockedReason"]) {
        "FRONT_SENSOR_UNAVAILABLE" -> "Forward blocked: front distance sensor unavailable"
        "BACK_SENSOR_UNAVAILABLE" -> "Reverse blocked: rear distance sensor unavailable"
        "FRONT_OBSTACLE" -> "Forward blocked: obstacle within 25 cm"
        "BACK_OBSTACLE" -> "Reverse blocked: obstacle within 25 cm"
        "SPEED_ZERO" -> "Set speed above zero to move"
        "PWM_INIT_FAILED" -> "Motor PWM setup failed; check firmware and board"
        "CONTROL_DISCONNECTED" -> "Control connection lost"
        "COMMAND_TIMEOUT" -> "Stopped: movement command timeout"
        else -> "Ready · hold an arrow to drive"
    }
    val motor: String get() = data["motor"] as String
    val front: String get() = obstacle("us1Valid", "frontBlocked")
    val back: String get() = obstacle("us2Valid", "backBlocked")
    private fun obstacle(valid: String, blocked: String) = when {
        data[valid] != true -> "sensor unavailable"
        data[blocked] == true -> "OBSTACLE"
        else -> "clear"
    }
    fun number(key: String): Number? {
        if (key == "us1" && data["us1Valid"] != true) return null
        if (key == "us2" && data["us2Valid"] != true) return null
        return (data[key] as? Number)?.takeIf { it.toDouble().isFinite() }
    }
    companion object {
        fun from(data: Map<String, Any?>): Telemetry {
            require(data["motor"] in listOf("STOP", "FORWARD", "BACKWARD", "LEFT", "RIGHT"))
            require(data["speed"] is Number && data["servo"] is Number)
            return Telemetry(data)
        }
    }
}
