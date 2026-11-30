package com.remotehelp

import android.content.Context
import android.util.Log
import org.json.JSONObject
import org.webrtc.AddIceObserver
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

// ponytail: STUN only. When both phones are on mobile data this usually fails, so add a TURN server
// (free tiers: Cloudflare Calls TURN, metered.ca) on the commented line below.
val ICE_SERVERS = listOf(
    PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
    // PeerConnection.IceServer.builder("turn:YOUR_TURN_HOST:3478").setUsername("USER").setPassword("PASS").createIceServer(),
)

object Rtc {
    val egl: EglBase by lazy { EglBase.create() }
    private var f: PeerConnectionFactory? = null

    fun factory(ctx: Context): PeerConnectionFactory = f ?: run {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions()
        )
        PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory().also { f = it }
    }

    fun peer(ctx: Context, obs: Obs): PeerConnection {
        val cfg = PeerConnection.RTCConfiguration(ICE_SERVERS).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        return factory(ctx).createPeerConnection(cfg, obs)!!
    }

    /** Create an offer (host) or answer (viewer), apply it locally and send it to the other phone. */
    fun sendLocal(pc: PeerConnection, offer: Boolean) {
        val o = object : Sdp() {
            override fun onCreateSuccess(d: SessionDescription) {
                pc.setLocalDescription(Sdp(), d)
                Signaling.send(JSONObject().put("t", d.type.canonicalForm()).put("sdp", d.description))
            }
        }
        if (offer) pc.createOffer(o, MediaConstraints()) else pc.createAnswer(o, MediaConstraints())
    }

    /** Apply an offer / answer / ICE candidate received from the other phone. */
    fun onSignal(pc: PeerConnection, m: JSONObject) {
        when (m.optString("t")) {
            "offer" -> pc.setRemoteDescription(object : Sdp() {
                override fun onSetSuccess() { sendLocal(pc, offer = false) }
            }, SessionDescription(SessionDescription.Type.OFFER, m.getString("sdp")))
            "answer" -> pc.setRemoteDescription(Sdp(), SessionDescription(SessionDescription.Type.ANSWER, m.getString("sdp")))
            // The observer variant is queued behind setRemoteDescription, so early candidates aren't dropped.
            "ice" -> pc.addIceCandidate(IceCandidate(m.getString("m"), m.getInt("i"), m.getString("c")), object : AddIceObserver {
                override fun onAddSuccess() {}
                override fun onAddFailure(e: String?) { Log.w("rtc", "ice: $e") }
            })
        }
    }
}

/** PeerConnection.Observer with empty defaults; sends our ICE candidates to the other phone. */
open class Obs : PeerConnection.Observer {
    override fun onIceCandidate(c: IceCandidate) {
        Signaling.send(JSONObject().put("t", "ice").put("c", c.sdp).put("m", c.sdpMid).put("i", c.sdpMLineIndex))
    }
    override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
    override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {}
    override fun onIceConnectionReceivingChange(b: Boolean) {}
    override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
    override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
    override fun onAddStream(s: MediaStream?) {}
    override fun onRemoveStream(s: MediaStream?) {}
    override fun onDataChannel(d: DataChannel?) {}
    override fun onRenegotiationNeeded() {}
}

open class Sdp : SdpObserver {
    override fun onCreateSuccess(d: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(e: String?) { Log.e("rtc", "create: $e") }
    override fun onSetFailure(e: String?) { Log.e("rtc", "set: $e") }
}
