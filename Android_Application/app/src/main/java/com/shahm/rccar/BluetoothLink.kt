package com.shahm.rccar

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Handler
import android.os.Looper
import java.util.UUID
import java.util.concurrent.Executors

@SuppressLint("MissingPermission")
class BluetoothLink(private val onState: (Boolean, String) -> Unit, private val onLine: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var generation = 0
    @Volatile private var movementEpoch = 0
    @Volatile var connected = false
        private set

    fun connect(device: BluetoothDevice) {
        disconnect()
        val token = generation
        onState(false, "Connecting to ${device.name ?: device.address}…")
        Thread({
            try {
                val candidate = device.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"))
                synchronized(this) {
                    if (token != generation) { candidate.close(); return@Thread }
                    socket = candidate
                }
                candidate.connect()
                main.post {
                    if (token == generation) { connected = true; onState(true, "Connected · ${device.name ?: "RC-CAR"}") }
                }
                val framer = LineFramer()
                val bytes = ByteArray(1024)
                while (token == generation) {
                    val count = candidate.inputStream.read(bytes)
                    if (count < 0) throw java.io.EOFException("Bluetooth disconnected")
                    for (line in framer.accept(bytes, count)) main.post { if (token == generation) onLine(line) }
                }
            } catch (e: Exception) { fail(token, e.message ?: "Bluetooth error") }
        }, "RC-Bluetooth-reader").start()
        main.postDelayed({ if (token == generation && !connected) fail(token, "Connection timed out. Pair RC-CAR and retry.") }, 12000)
    }

    fun send(command: String) {
        if (command == "S") movementEpoch++
        if (!connected) return
        val token = generation
        val epoch = movementEpoch
        val movement = command in listOf("F", "B", "L", "R")
        writer.execute {
            if (token != generation || !connected) return@execute
            if (movement && epoch != movementEpoch) return@execute
            try { socket?.outputStream?.write((command + "\n").toByteArray(Charsets.US_ASCII)) }
            catch (e: Exception) { fail(token, e.message ?: "Bluetooth write failed") }
        }
    }

    /** Invalidate queued writes before scheduling the final stop and closing the old socket. */
    @Synchronized fun disconnect() {
        generation++
        movementEpoch++
        connected = false
        val old = socket
        socket = null
        if (old != null) {
            writer.execute { try { old.outputStream.write("S\n".toByteArray()) } catch (_: Exception) {} finally { try { old.close() } catch (_: Exception) {} } }
            // A blocked write must not keep a connection alive indefinitely.
            main.postDelayed({ try { old.close() } catch (_: Exception) {} }, 150)
        }
    }

    private fun fail(token: Int, reason: String) {
        main.post { if (token == generation) { disconnect(); onState(false, reason) } }
    }
    fun close() { disconnect(); writer.shutdown() }
}
