package com.alamin7ah.duotalk

import android.Manifest
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@Composable
internal fun NativeCallUi(userId: String, peerId: String, peerName: String, video: Boolean, incomingCallId: String? = null, onEnd: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Preparing call…") }
    var muted by remember { mutableStateOf(false) }
    var speaker by remember { mutableStateOf(video) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var peerPhoto by remember { mutableStateOf("") }
    var frontCamera by remember { mutableStateOf(true) }
    var cameraError by remember { mutableStateOf("") }
    var remoteTrack by remember { mutableStateOf<VideoTrack?>(null) }
    var localTrack by remember { mutableStateOf<VideoTrack?>(null) }
    var remoteView by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    var localView by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    val engine = remember(userId, peerId) {
        NativeWebRtcCallController(context, userId, { status = it }, { remoteTrack = it })
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val audioGranted = grants[Manifest.permission.RECORD_AUDIO] == true
        val cameraGranted = !video || grants[Manifest.permission.CAMERA] == true
        if (!audioGranted || !cameraGranted) {
            status = if (video) "Microphone and camera permission are required." else "Microphone permission is required."
        } else {
            scope.launch {
                runCatching {
                    if (incomingCallId.isNullOrBlank()) engine.startOutgoing(peerId, peerName, video) else engine.acceptIncoming(incomingCallId, video)
                    localTrack = engine.localVideoTrack()
                    frontCamera = engine.isFrontFacing()
                    engine.setSpeaker(speaker)
                    ContextCompat.startForegroundService(context, Intent(context, DuoTalkCallForegroundService::class.java).putExtra("video", video))
                }.onFailure { status = it.localizedMessage ?: "Could not start call" }
            }
        }
    }

    LaunchedEffect(peerId) {
        runCatching { peerPhoto = FirebaseFirestore.getInstance().collection("users").document(peerId).get().await().getString("photoURL").orEmpty() }
    }
    LaunchedEffect(peerId, video, incomingCallId) {
        val requested = if (video) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA) else arrayOf(Manifest.permission.RECORD_AUDIO)
        permissionLauncher.launch(requested)
    }
    LaunchedEffect(status) {
        if (status == "Connected") {
            while (true) {
                delay(1000)
                elapsedSeconds++
            }
        }
    }
    LaunchedEffect(status) {
        if (status == "Ringing…") {
            delay(45000)
            if (status == "Ringing…") {
                runCatching { engine.endCall() }
                context.stopService(Intent(context, DuoTalkCallForegroundService::class.java))
                onEnd()
            }
        } else if (status == "Call ended") {
            context.stopService(Intent(context, DuoTalkCallForegroundService::class.java))
            delay(1200)
            onEnd()
        }
    }
    DisposableEffect(remoteView, localView) { onDispose { remoteView?.release(); localView?.release() } }
    DisposableEffect(engine) { onDispose { engine.dispose() } }
    DisposableEffect(remoteTrack, remoteView) {
        if (remoteTrack != null && remoteView != null) remoteTrack?.addSink(remoteView)
        onDispose { if (remoteTrack != null && remoteView != null) remoteTrack?.removeSink(remoteView) }
    }
    DisposableEffect(localTrack, localView) {
        if (localTrack != null && localView != null) localTrack?.addSink(localView)
        onDispose { if (localTrack != null && localView != null) localTrack?.removeSink(localView) }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF080B0A)).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(26.dp))
        Text(if (video) "Video call" else "Audio call", color = Color.White.copy(alpha = .7f))
        Text(peerName, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text("@" + peerId, color = Color.White.copy(alpha = .65f), fontSize = 13.sp)
        Spacer(Modifier.height(18.dp))
        if (video) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(factory = { ctx -> SurfaceViewRenderer(ctx).also { it.init(engine.eglContext(), null); it.setEnableHardwareScaler(true); remoteView = it } }, modifier = Modifier.fillMaxSize())
                AndroidView(factory = { ctx -> SurfaceViewRenderer(ctx).also { it.init(engine.eglContext(), null); it.setEnableHardwareScaler(true); it.setMirror(frontCamera); localView = it } }, modifier = Modifier.align(Alignment.BottomEnd).size(width = 112.dp, height = 160.dp))
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                NativeAvatar(peerName, peerPhoto, 250.dp, Modifier.alpha(.13f))
                NativeAvatar(peerName, peerPhoto, 126.dp)
            }
        }
        Text(if (status == "Connected") "${elapsedSeconds / 60}:${(elapsedSeconds % 60).toString().padStart(2, '0')}" else status, color = Color.White.copy(alpha = .85f), fontSize = 14.sp)
        if (cameraError.isNotBlank()) Text("Camera switch failed: " + cameraError, color = Color(0xFFFF8A80), fontSize = 11.sp)
        Spacer(Modifier.height(28.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = { muted = !muted; engine.setMuted(muted) }) {
                Icon(if (muted) Icons.Default.MicOff else Icons.Default.Mic, "Mute")
            }
            FilledTonalIconButton(onClick = { speaker = !speaker; engine.setSpeaker(speaker) }) {
                Icon(if (speaker) Icons.Default.VolumeUp else Icons.Default.VolumeOff, "Speaker")
            }
            if (video) FilledTonalIconButton(onClick = { engine.switchCamera(onFacingChanged = { facing -> scope.launch { frontCamera = facing; localView?.setMirror(facing); cameraError = "" } }, onError = { reason -> cameraError = reason }) }) {
                Icon(Icons.Default.Cameraswitch, "Switch camera")
            }
            FloatingActionButton(onClick = {
                scope.launch { runCatching { engine.endCall() }; context.stopService(Intent(context, DuoTalkCallForegroundService::class.java)); onEnd() }
            }, containerColor = Color(0xFFE53935), contentColor = Color.White) {
                Icon(Icons.Default.CallEnd, "End call")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
