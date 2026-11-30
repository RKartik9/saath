package com.remotehelp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.PeerConnection
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource

/** Runs on the parent's phone while they share: screen capture → WebRTC, and control messages → ControlService. */
class HostService : Service() {
    companion object {
        @Volatile var instance: HostService? = null
        var onEnded: (() -> Unit)? = null // lets the main screen reset when sharing stops
        private const val IDLE_MS = 15 * 60_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val idle = Runnable { stop() }
    private var pc: PeerConnection? = null
    private var dc: DataChannel? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var source: VideoSource? = null
    private var helper: SurfaceTextureHelper? = null

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        @Suppress("DEPRECATION")
        val data = i?.getParcelableExtra<Intent>("data")
        if (i?.action == "stop" || data == null || instance != null) {
            if (instance == null) stopSelf() else if (i?.action == "stop") stop()
            return START_NOT_STICKY
        }
        instance = this
        // Android 14+: must be a mediaProjection foreground service before the capture starts.
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, notification())

        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        val scale = minOf(1f, 1280f / maxOf(dm.widthPixels, dm.heightPixels))
        // ponytail: capture size is fixed at start; if the parent rotates the phone the picture gets squashed.
        val w = (dm.widthPixels * scale).toInt() and 1.inv()
        val h = (dm.heightPixels * scale).toInt() and 1.inv()

        val factory = Rtc.factory(this)
        helper = SurfaceTextureHelper.create("capture", Rtc.egl.eglBaseContext)
        source = factory.createVideoSource(true)
        capturer = ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
            override fun onStop() { main.post { stop() } } // stopped from the system UI
        }).apply {
            initialize(helper, this@HostService, source!!.capturerObserver)
            startCapture(w, h, 15)
        }

        val pc = Rtc.peer(this, object : Obs() {
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState?) {
                if (s == PeerConnection.PeerConnectionState.CONNECTED) main.post {
                    Toast.makeText(this@HostService, localized().getString(R.string.connected), Toast.LENGTH_SHORT).show()
                }
                if (s == PeerConnection.PeerConnectionState.FAILED) main.post { stop() }
            }
        })
        this.pc = pc
        pc.addTrack(factory.createVideoTrack("screen", source))
        dc = pc.createDataChannel("ctl", DataChannel.Init()).apply {
            registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(p: Long) {}
                // Helper's app closed (End, Back, or left the screen): the link closes, so stop right away.
                override fun onStateChange() {
                    if (dc?.state() == DataChannel.State.CLOSED) main.post { stop() }
                }
                override fun onMessage(b: DataChannel.Buffer) {
                    val bytes = ByteArray(b.data.remaining()).also { b.data.get(it) }
                    val m = runCatching { JSONObject(String(bytes)) }.getOrNull() ?: return
                    main.post { resetIdle(); ControlService.instance?.handle(m) }
                }
            })
        }

        Signaling.adopt(this)
        Signaling.listener = { m ->
            when (m.optString("t")) {
                "bye", "error" -> stop()
                else -> this.pc?.let { Rtc.onSignal(it, m) }
            }
        }
        Rtc.sendLocal(pc, offer = true)
        ControlService.instance?.showBanner(true)
        resetIdle()
        return START_NOT_STICKY
    }

    private fun resetIdle() { main.removeCallbacks(idle); main.postDelayed(idle, IDLE_MS) }

    fun stop() {
        if (instance !== this) return
        instance = null
        main.removeCallbacks(idle)
        Signaling.close() // server tells the helper "bye"
        ControlService.instance?.showBanner(false)
        runCatching { capturer?.stopCapture() }
        capturer?.dispose()
        dc?.unregisterObserver(); dc?.dispose()
        pc?.dispose()
        source?.dispose()
        helper?.dispose()
        capturer = null; dc = null; pc = null; source = null; helper = null
        onEnded?.invoke()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { stop(); super.onDestroy() }

    private fun notification(): Notification {
        val l = localized()
        val nm = getSystemService(NotificationManager::class.java)
        // Silent: LOW importance shows the notification (with Stop) but never plays a sound or pops up.
        // A channel's sound can't be changed after creation, so this uses a new id and removes the old noisy one.
        nm.deleteNotificationChannel("session")
        nm.createNotificationChannel(NotificationChannel("session_silent", l.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        val stopIntent = PendingIntent.getService(
            this, 0, Intent(this, HostService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "session_silent")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(l.getString(R.string.notif_title))
            .setContentText(l.getString(R.string.notif_text))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null as Icon?, l.getString(R.string.stop), stopIntent).build())
            .build()
    }
}
