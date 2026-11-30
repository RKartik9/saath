package com.remotehelp

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// Signaling server on Render. For local testing use ws://<mac-ip>:8080 and re-add
// android:usesCleartextTraffic="true" to the manifest.
const val SERVER_URL = "wss://saath-signaling.onrender.com"

/** One signaling connection per app (a phone is either helping or being helped). Messages arrive on the main thread. */
object Signaling {
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
    private var ws: WebSocket? = null
    var listener: (JSONObject) -> Unit = {}

    fun open(first: JSONObject) {
        close()
        ws = http.newWebSocket(Request.Builder().url(SERVER_URL).build(), object : WebSocketListener() {
            override fun onOpen(w: WebSocket, r: Response) { w.send(first.toString()) }
            override fun onMessage(w: WebSocket, text: String) {
                val m = runCatching { JSONObject(text) }.getOrNull() ?: return
                main.post { if (w === ws) listener(m) }
            }
            override fun onFailure(w: WebSocket, t: Throwable, r: Response?) {
                main.post { if (w === ws) listener(JSONObject().put("t", "error").put("e", "network")) }
            }
        })
    }

    fun send(m: JSONObject) { ws?.send(m.toString()) }

    fun close() { ws?.close(1000, null); ws = null }
}
