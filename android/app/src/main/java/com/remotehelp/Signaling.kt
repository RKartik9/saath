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
    // Render's free server sleeps when idle and takes up to ~50s to wake, so wait up to 60s for the first answer.
    private val http = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var ws: WebSocket? = null
    private var owner: Any? = null
    var listener: (JSONObject) -> Unit = {}

    /** [who] = the screen/service that opened it; only it (or a takeover via [adopt]) can close it. */
    fun open(first: JSONObject, who: Any) {
        close()
        owner = who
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

    /** HostService takes over the connection MainActivity opened. */
    fun adopt(who: Any) { owner = who }

    /**
     * Close the connection, but only if [who] still owns it. Android can run an old screen's onDestroy
     * seconds later, after a new screen already opened a fresh connection; that late call must not kill it.
     */
    fun close(who: Any? = null) {
        if (who != null && who !== owner) return
        ws?.close(1000, null); ws = null; owner = null
    }
}
