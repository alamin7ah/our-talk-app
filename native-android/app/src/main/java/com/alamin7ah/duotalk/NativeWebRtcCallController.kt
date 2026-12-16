package com.alamin7ah.duotalk

import android.content.Context
import android.media.AudioManager
import org.webrtc.*
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.auth.FirebaseAuth
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import kotlinx.coroutines.withContext
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native WebRTC signalling follows the existing Duo Talk callSessions schema:
 * offer/answer and callSessions/{id}/candidates with {from,candidate,createdAt}.
 */
class NativeWebRtcCallController(
    context: Context,
    private val userId: String,
    private val onStatus: (String) -> Unit,
    private val onRemoteVideo: (VideoTrack?) -> Unit
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousAudioMode = AudioManager.MODE_NORMAL
    private var previousSpeakerState = false
    private var audioConfigured = false
    private val db = FirebaseFirestore.getInstance()
    private val scope = CoroutineScope(Dispatchers.Main)
    private val closed = AtomicBoolean(false)
    private val egl = EglBase.create()
    private val factory: PeerConnectionFactory
    private var peer: PeerConnection? = null
    private var localAudio: AudioTrack? = null
    private var localVideo: VideoTrack? = null
    private var capturer: CameraVideoCapturer? = null
    private var source: VideoSource? = null
    private var iceListener: ListenerRegistration? = null
    private var callListener: ListenerRegistration? = null
    private var callId: String = ""
    private var peerId: String = ""
    private var outgoing = false
    private var historyRecorded = false
    private var frontFacing = true
    private val queuedIce = mutableListOf<IceCandidate>()
    private val seenIce = mutableSetOf<String>()

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    fun eglContext() = egl.eglBaseContext
    fun localVideoTrack(): VideoTrack? = localVideo

    private fun createPeer(): PeerConnection {
        val config = PeerConnection.RTCConfiguration(
            listOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
            )
        ).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
        return factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> onStatus("Connected")
                    PeerConnection.IceConnectionState.DISCONNECTED -> onStatus("Reconnecting…")
                    PeerConnection.IceConnectionState.FAILED -> onStatus("Connection failed")
                    PeerConnection.IceConnectionState.CLOSED -> onStatus("Call ended")
                    else -> Unit
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidate(candidate: IceCandidate) {
                val id = callId
                if (id.isBlank()) return
                val payload = mapOf(
                    "from" to userId,
                    "candidate" to mapOf(
                        "candidate" to candidate.sdp,
                        "sdpMid" to candidate.sdpMid,
                        "sdpMLineIndex" to candidate.sdpMLineIndex
                    ),
                    "createdAt" to System.currentTimeMillis()
                )
                db.collection("callSessions").document(id).collection("candidates").add(payload)
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) {}
            override fun onRemoveStream(stream: MediaStream) {}
            override fun onDataChannel(channel: DataChannel) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
                val track = receiver.track()
                if (track is VideoTrack) onRemoteVideo(track)
            }
            override fun onTrack(transceiver: RtpTransceiver) {
                val track = transceiver.receiver.track()
                if (track is VideoTrack) onRemoteVideo(track)
            }
        }) ?: error("Could not create WebRTC peer connection")
    }

    private fun prepareMedia(video: Boolean) {
        if (!audioConfigured) {
            previousAudioMode = audioManager.mode
            previousSpeakerState = audioManager.isSpeakerphoneOn
            audioConfigured = true
        }
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = video
        val audioConstraints = MediaConstraints()
        val audioSource = factory.createAudioSource(audioConstraints)
        localAudio = factory.createAudioTrack("duo_audio_$userId", audioSource)
        val stream = factory.createLocalMediaStream("duo_stream_$userId")
        stream.addTrack(localAudio!!)
        if (video) {
            val enumerator: CameraEnumerator = Camera2Enumerator(appContext)
            val device = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
                ?: enumerator.deviceNames.firstOrNull()
            if (device != null) {
                frontFacing = enumerator.isFrontFacing(device)
                capturer = enumerator.createCapturer(device, null)
                if (capturer != null) {
                    source = factory.createVideoSource(false)
                    capturer!!.initialize(SurfaceTextureHelper.create("DuoTalkCamera", egl.eglBaseContext), appContext, source!!.capturerObserver)
                    capturer!!.startCapture(1280, 720, 24)
                    localVideo = factory.createVideoTrack("duo_video_$userId", source!!)
                    stream.addTrack(localVideo!!)
                }
            }
        }
        peer?.addStream(stream)
    }

    suspend fun startOutgoing(receiverId: String, receiverName: String, video: Boolean): String {
        cleanupPeer()
        callId = "call_" + System.currentTimeMillis() + "_" + (1000..9999).random()
        peerId = receiverId
        outgoing = true
        historyRecorded = false
        closed.set(false)
        val ref = db.collection("callSessions").document(callId)
        ref.set(
            mapOf(
                "callId" to callId, "callerId" to userId, "callerName" to (db.collection("users").document(userId).get().await().getString("name") ?: userId),
                "receiverId" to receiverId, "receiverName" to receiverName,
                "mode" to if (video) "Video Call" else "Audio Call",
                "status" to "preparing", "createdAt" to System.currentTimeMillis()
            )
        ).await()
        peer = createPeer()
        prepareMedia(video)
        val offer = suspendOffer(peer!!)
        suspendSetLocal(peer!!, offer)
        ref.set(
            mapOf("status" to "ringing", "offer" to mapOf("type" to offer.type.canonicalForm(), "sdp" to offer.description)),
            com.google.firebase.firestore.SetOptions.merge()
        ).await()
        listen(callId)
        notifyGateway("call", callId)
        onStatus("Ringing…")
        return callId
    }

    suspend fun acceptIncoming(id: String, video: Boolean) {
        cleanupPeer()
        callId = id
        outgoing = false
        historyRecorded = false
        closed.set(false)
        val ref = db.collection("callSessions").document(id)
        val snap = ref.get().await()
        val data = snap.data ?: error("Call no longer exists")
        peerId = data["callerId"] as? String ?: ""
        peer = createPeer()
        prepareMedia(video)
        val offerMap = data["offer"] as? Map<*, *> ?: error("Call offer is missing")
        val offer = SessionDescription(
            SessionDescription.Type.OFFER,
            offerMap["sdp"] as? String ?: error("Invalid call offer")
        )
        suspendSetRemote(peer!!, offer)
        flushQueuedIce()
        val answer = suspendAnswer(peer!!)
        suspendSetLocal(peer!!, answer)
        ref.set(
            mapOf(
                "status" to "accepted",
                "answer" to mapOf("type" to answer.type.canonicalForm(), "sdp" to answer.description),
                "answeredAt" to System.currentTimeMillis()
            ),
            com.google.firebase.firestore.SetOptions.merge()
        ).await()
        listen(id)
        onStatus("Connecting…")
    }

    private fun listen(id: String) {
        callListener?.remove()
        callListener = db.collection("callSessions").document(id).addSnapshotListener { snap, error ->
            if (error != null || snap == null || !snap.exists()) return@addSnapshotListener
            val data = snap.data ?: return@addSnapshotListener
            val status = data["status"] as? String ?: ""
            if (outgoing && status == "accepted" && peer?.remoteDescription == null) {
                val answer = data["answer"] as? Map<*, *>
                val sdp = answer?.get("sdp") as? String
                if (!sdp.isNullOrBlank()) {
                    val desc = SessionDescription(SessionDescription.Type.ANSWER, sdp)
                    peer?.setRemoteDescription(object : SdpObserver by NoopSdpObserver {
                        override fun onSetSuccess() { scope.launch { flushQueuedIce() } }
                    }, desc)
                }
            }
            if (status == "ended" || status == "declined" || status == "missed") {
                if (!historyRecorded) {
                    historyRecorded = true
                    scope.launch {
                        runCatching {
                            val caller = data["callerId"] as? String ?: userId
                            val receiver = data["receiverId"] as? String ?: peerId
                            val mode = data["mode"] as? String ?: "Audio Call"
                            val answeredAt = (data["answeredAt"] as? Number)?.toLong()
                            recordNativeCallHistory(db, id, caller, receiver, mode, answeredAt)
                        }
                    }
                }
                onStatus("Call ended")
                cleanupPeer()
            }
        }
        iceListener?.remove()
        iceListener = db.collection("callSessions").document(id).collection("candidates")
            .addSnapshotListener { snap, error ->
                if (error != null || snap == null) return@addSnapshotListener
                snap.documentChanges.forEach { change ->
                    val row = change.document.data
                    val from = row["from"] as? String ?: return@forEach
                    if (from == userId || !seenIce.add(change.document.id)) return@forEach
                    val c = row["candidate"] as? Map<*, *> ?: return@forEach
                    val candidate = IceCandidate(
                        c["sdpMid"] as? String,
                        (c["sdpMLineIndex"] as? Number)?.toInt() ?: 0,
                        c["candidate"] as? String ?: return@forEach
                    )
                    if (peer?.remoteDescription != null) peer?.addIceCandidate(candidate) else queuedIce.add(candidate)
                }
            }
    }

    private fun flushQueuedIce() {
        val pc = peer ?: return
        if (pc.remoteDescription == null) return
        queuedIce.toList().forEach { pc.addIceCandidate(it) }
        queuedIce.clear()
    }

    suspend fun endCall() {
        val id = callId
        if (id.isNotBlank()) {
            historyRecorded = true
            runCatching {
                val doc = db.collection("callSessions").document(id).get().await()
                val data = doc.data ?: emptyMap<String, Any>()
                val caller = data["callerId"] as? String ?: userId
                val receiver = data["receiverId"] as? String ?: peerId
                val mode = data["mode"] as? String ?: "Audio Call"
                val answeredAt = data["answeredAt"] as? Number
                val wasAnswered = answeredAt != null
                val now = System.currentTimeMillis()
                val duration = if (answeredAt != null) ((now - answeredAt.toLong()) / 1000L).coerceAtLeast(0L) else 0L
                val video = mode.contains("video", true)
                val label = if (video) "Video call" else "Audio call"
                val durationLabel = String.format("%02d:%02d", duration / 60, duration % 60)
                val logText = if (wasAnswered) label + " • " + durationLabel else "Missed " + label.lowercase()
                val callerProfile = db.collection("users").document(caller).get().await()
                val receiverProfile = db.collection("users").document(receiver).get().await()
                val roomKey = listOf(caller, receiver).sorted().joinToString("__")
                val callLog = mapOf(
                    "id" to id, "roomKey" to roomKey, "callerId" to caller,
                    "callerName" to (callerProfile.getString("name") ?: caller),
                    "receiverId" to receiver, "receiverName" to (receiverProfile.getString("name") ?: receiver),
                    "mode" to mode, "status" to if (wasAnswered) "connected" else "missed",
                    "durationSec" to duration, "logText" to logText,
                    "time" to java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(now)),
                    "createdAt" to now
                )
                db.collection("callLogs").document(id).set(callLog, com.google.firebase.firestore.SetOptions.merge()).await()
                val callMessage = mapOf(
                    "id" to "callmsg_" + id, "roomKey" to roomKey, "senderId" to caller,
                    "senderName" to (callerProfile.getString("name") ?: caller), "receiverId" to receiver,
                    "kind" to "call_log", "text" to logText, "callMode" to mode,
                    "callStatus" to if (wasAnswered) "connected" else "missed",
                    "durationSec" to duration, "time" to callLog["time"], "createdAt" to now,
                    "deletedFor" to emptyList<String>(), "deletedForEveryone" to false
                )
                db.collection("messages").document("callmsg_" + id).set(callMessage, com.google.firebase.firestore.SetOptions.merge()).await()
                db.collection("callSessions").document(id).set(
                    mapOf("status" to "ended", "endedAt" to System.currentTimeMillis()),
                    com.google.firebase.firestore.SetOptions.merge()
                ).await()
                notifyGateway(if (wasAnswered) "call_end" else "call_cancel", id)
            }
        }
        cleanupPeer()
        onStatus("Call ended")
    }

    private suspend fun notifyGateway(kind: String, id: String) {
        val token = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token ?: return
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("kind", kind).put("documentId", id).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/notify").header("Authorization", "Bearer " + token).post(body).build()
            OkHttpClient().newCall(request).execute().close()
        }
    }

    fun isFrontFacing(): Boolean = frontFacing
    fun switchCamera(onFacingChanged: (Boolean) -> Unit, onError: (String) -> Unit = {}) {
        val camera = capturer
        if (camera == null) {
            onError("Camera is not ready yet.")
            return
        }
        camera.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                frontFacing = isFrontCamera
                onFacingChanged(isFrontCamera)
            }
            override fun onCameraSwitchError(errorDescription: String) {
                onError(errorDescription.ifBlank { "This device could not switch cameras." })
            }
        })
    }
    fun setSpeaker(enabled: Boolean) { audioManager.isSpeakerphoneOn = enabled }
    fun setMuted(muted: Boolean) { localAudio?.setEnabled(!muted) }
    fun setCameraEnabled(enabled: Boolean) { localVideo?.setEnabled(enabled) }

    fun cleanupPeer() {
        callListener?.remove(); callListener = null
        iceListener?.remove(); iceListener = null
        onRemoteVideo(null)
        runCatching { capturer?.stopCapture() }
        capturer?.dispose(); capturer = null
        localVideo?.dispose(); localVideo = null
        localAudio?.dispose(); localAudio = null
        source?.dispose(); source = null
        peer?.close(); peer?.dispose(); peer = null
        queuedIce.clear(); seenIce.clear()
        if (audioConfigured) {
            runCatching { audioManager.isSpeakerphoneOn = previousSpeakerState; audioManager.mode = previousAudioMode }
            audioConfigured = false
        }
    }

    fun dispose() {
        if (closed.compareAndSet(false, true)) {
            cleanupPeer()
            factory.dispose()
            egl.release()
        }
    }

    private suspend fun suspendOffer(pc: PeerConnection): SessionDescription =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            pc.createOffer(object : SdpObserver by NoopSdpObserver {
                override fun onCreateSuccess(desc: SessionDescription) { cont.resumeWith(Result.success(desc)) }
                override fun onCreateFailure(error: String) { cont.resumeWith(Result.failure(IllegalStateException(error))) }
            }, MediaConstraints())
        }

    private suspend fun suspendAnswer(pc: PeerConnection): SessionDescription =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            pc.createAnswer(object : SdpObserver by NoopSdpObserver {
                override fun onCreateSuccess(desc: SessionDescription) { cont.resumeWith(Result.success(desc)) }
                override fun onCreateFailure(error: String) { cont.resumeWith(Result.failure(IllegalStateException(error))) }
            }, MediaConstraints())
        }

    private suspend fun suspendSetLocal(pc: PeerConnection, desc: SessionDescription) {
        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
            pc.setLocalDescription(object : SdpObserver by NoopSdpObserver {
                override fun onSetSuccess() { cont.resumeWith(Result.success(Unit)) }
                override fun onSetFailure(error: String) { cont.resumeWith(Result.failure(IllegalStateException(error))) }
            }, desc)
        }
    }

    private suspend fun suspendSetRemote(pc: PeerConnection, desc: SessionDescription) {
        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
            pc.setRemoteDescription(object : SdpObserver by NoopSdpObserver {
                override fun onSetSuccess() { cont.resumeWith(Result.success(Unit)) }
                override fun onSetFailure(error: String) { cont.resumeWith(Result.failure(IllegalStateException(error))) }
            }, desc)
        }
    }

    private object NoopSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}
