package com.shahm.rccar

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

class CameraStream(private val onFrame: (Bitmap) -> Unit, private val onState: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0
    @Volatile private var connection: HttpURLConnection? = null
    fun start(host: String) {
        stop()
        val token = generation
        val framePending = AtomicBoolean(false) // Each retry owns its own render queue.
        onState("Connecting camera · http://$host/stream")
        Thread({
            var conn: HttpURLConnection? = null
            try {
                conn = URL("http://$host/stream").openConnection() as HttpURLConnection
                conn.connectTimeout = 5000; conn.readTimeout = 5000
                conn.instanceFollowRedirects = false
                synchronized(this) {
                    if (token != generation) return@Thread
                    connection = conn
                }
                verifyCameraResponse(conn.responseCode, conn.contentType)
                conn.inputStream.buffered(16384).use { input ->
                    while (token == generation) {
                        val jpeg = MjpegFrames.next(input)
                        if (framePending.compareAndSet(false, true)) {
                            val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                                ?: throw java.io.IOException("Invalid camera image")
                            main.post {
                                framePending.set(false)
                                if (token == generation) { onFrame(bitmap); onState("LIVE · Wi-Fi camera") }
                                else bitmap.recycle()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                main.post { if (token == generation) onState(cameraFailureMessage(host, e)) }
            } finally { conn?.disconnect() }
        }, "RC-Camera").start()
    }
    @Synchronized fun stop() {
        generation++
        val old = connection; connection = null
        if (old != null) Thread({ old.disconnect() }, "RC-Camera-close").start()
    }
}
