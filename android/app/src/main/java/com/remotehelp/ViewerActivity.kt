package com.remotehelp

import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.RendererCommon
import org.webrtc.RtpReceiver
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import kotlin.math.hypot

/** Runs on the helper's phone: shows the remote screen and sends touches/keys/text. */
class ViewerActivity : AppCompatActivity() {
    private lateinit var renderer: SurfaceViewRenderer
    private lateinit var stage: View
    private lateinit var statusBox: View
    private lateinit var status: TextView
    private var pc: PeerConnection? = null
    @Volatile private var dc: DataChannel? = null
    @Volatile private var vw = 0
    @Volatile private var vh = 0
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(R.layout.activity_viewer)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stage = findViewById(R.id.stage)
        stage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitRenderer() }
        statusBox = findViewById(R.id.statusBox)
        status = findViewById(R.id.status)

        renderer = findViewById<SurfaceViewRenderer>(R.id.screen).apply {
            init(Rtc.egl.eglBaseContext, object : RendererCommon.RendererEvents {
                override fun onFirstFrameRendered() {
                    runOnUiThread {
                        statusBox.visibility = View.GONE
                        Toast.makeText(this@ViewerActivity, R.string.connected, Toast.LENGTH_SHORT).show()
                    }
                }
                override fun onFrameResolutionChanged(w: Int, h: Int, rot: Int) {
                    if (rot % 180 == 0) { vw = w; vh = h } else { vw = h; vh = w }
                    runOnUiThread { fitRenderer() }
                }
            })
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            setOnTouchListener { _, e -> onTouch(e); true }
        }

        fun key(k: String) = send(JSONObject().put("t", "key").put("k", k))
        findViewById<Button>(R.id.end).setOnClickListener { finish() }
        findViewById<Button>(R.id.keyBack).setOnClickListener { key("back") }
        findViewById<Button>(R.id.keyHome).setOnClickListener { key("home") }
        findViewById<Button>(R.id.keyApps).setOnClickListener { key("recents") }

        val typeRow = findViewById<View>(R.id.typeRow)
        val typed = findViewById<EditText>(R.id.typed)
        findViewById<Button>(R.id.keyType).setOnClickListener {
            typeRow.visibility = if (typeRow.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (typeRow.visibility == View.VISIBLE) typed.requestFocus()
        }
        val sendText = {
            if (typed.text.isNotEmpty()) send(JSONObject().put("t", "text").put("s", typed.text.toString()))
            typed.setText("")
        }
        findViewById<Button>(R.id.send).setOnClickListener { sendText() }
        typed.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { sendText(); true } else false }

        Signaling.listener = ::onSignal
        Signaling.open(JSONObject().put("t", "join").put("code", intent.getStringExtra("code")).put("name", deviceName()))
    }

    private fun onSignal(m: JSONObject) {
        when (m.optString("t")) {
            "joined" -> status.setText(R.string.wait_allow)
            "allow" -> status.setText(R.string.starting_video)
            "deny" -> end(R.string.they_declined)
            "bye" -> end(R.string.session_ended)
            "error" -> end(when (m.optString("e")) {
                "bad_code" -> R.string.bad_code
                "too_many_attempts" -> R.string.too_many
                else -> R.string.no_internet
            })
            "offer" -> {
                val p = Rtc.peer(this, object : Obs() {
                    override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) {
                        (r?.track() as? VideoTrack)?.addSink(renderer)
                    }
                    override fun onDataChannel(d: DataChannel?) { dc = d }
                    override fun onConnectionChange(s: PeerConnection.PeerConnectionState?) {
                        if (s == PeerConnection.PeerConnectionState.FAILED) runOnUiThread { end(R.string.conn_failed) }
                    }
                })
                pc = p
                Rtc.onSignal(p, m)
            }
            else -> pc?.let { Rtc.onSignal(it, m) }
        }
    }

    // ponytail: a gesture is replayed when your finger lifts (tap, long-press, swipe). Live dragging would need
    // StrokeDescription.continueStroke; add it if scrolling feels laggy.
    private fun onTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; downT = e.eventTime }
            MotionEvent.ACTION_UP -> {
                val a = norm(downX, downY) ?: return
                val moved = hypot(e.x - downX, e.y - downY) > 20
                val z = if (moved) norm(e.x, e.y) ?: return else a
                send(JSONObject().put("t", "swipe").put("x1", a.first).put("y1", a.second)
                    .put("x2", z.first).put("y2", z.second).put("ms", (e.eventTime - downT).coerceIn(30, 3000)))
            }
        }
    }

    /** Make the video view exactly the video's shape, as large as fits, centered. */
    private fun fitRenderer() {
        if (vw == 0 || vh == 0 || stage.width == 0) return
        val s = minOf(stage.width / vw.toFloat(), stage.height / vh.toFloat())
        val w = (vw * s).toInt()
        val h = (vh * s).toInt()
        val lp = renderer.layoutParams as FrameLayout.LayoutParams
        if (lp.width == w && lp.height == h) return
        lp.width = w; lp.height = h; lp.gravity = Gravity.CENTER
        renderer.layoutParams = lp
    }

    /** View pixel → 0..1 position on the remote screen, accounting for letterboxing. */
    private fun norm(x: Float, y: Float): Pair<Double, Double>? {
        if (vw == 0 || vh == 0) return null
        val s = minOf(renderer.width / vw.toFloat(), renderer.height / vh.toFloat())
        val ox = (renderer.width - vw * s) / 2
        val oy = (renderer.height - vh * s) / 2
        val nx = ((x - ox) / (vw * s)).toDouble()
        val ny = ((y - oy) / (vh * s)).toDouble()
        return if (nx in 0.0..1.0 && ny in 0.0..1.0) nx to ny else null
    }

    private fun send(m: JSONObject) {
        val d = dc ?: return
        if (d.state() == DataChannel.State.OPEN) d.send(DataChannel.Buffer(ByteBuffer.wrap(m.toString().toByteArray()), false))
    }

    private fun deviceName() = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    private fun end(msg: Int) {
        if (isFinishing) return
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        Signaling.close() // server tells the parent's phone "bye", which stops sharing
        dc?.dispose()
        pc?.dispose()
        renderer.release()
        super.onDestroy()
    }
}
