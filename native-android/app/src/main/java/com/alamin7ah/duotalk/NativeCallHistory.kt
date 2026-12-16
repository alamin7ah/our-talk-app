package com.alamin7ah.duotalk

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal suspend fun recordNativeCallHistory(
    db: FirebaseFirestore,
    callId: String,
    callerId: String,
    receiverId: String,
    mode: String,
    answeredAt: Long?
) {
    if (callId.isBlank() || callerId.isBlank() || receiverId.isBlank()) return
    val now = System.currentTimeMillis()
    val caller = db.collection("users").document(callerId).get().await()
    val receiver = db.collection("users").document(receiverId).get().await()
    val connected = answeredAt != null
    val duration = if (answeredAt != null) ((now - answeredAt).coerceAtLeast(0L) / 1000L) else 0L
    val video = mode.contains("video", true)
    val label = if (video) "Video call" else "Audio call"
    val durationLabel = String.format(Locale.getDefault(), "%02d:%02d", duration / 60, duration % 60)
    val logText = if (connected) "$label • $durationLabel" else "Missed ${label.lowercase(Locale.getDefault())}"
    val clock = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(now))
    val callerName = caller.getString("name") ?: callerId
    val receiverName = receiver.getString("name") ?: receiverId
    val callLog = mapOf(
        "id" to callId, "roomKey" to listOf(callerId, receiverId).sorted().joinToString("__"),
        "callerId" to callerId, "callerName" to callerName,
        "receiverId" to receiverId, "receiverName" to receiverName,
        "mode" to mode, "status" to if (connected) "connected" else "missed",
        "durationSec" to duration, "logText" to logText, "time" to clock, "createdAt" to now
    )
    db.collection("callLogs").document(callId).set(callLog, SetOptions.merge()).await()
    val callMessage = mapOf(
        "id" to "callmsg_" + callId, "roomKey" to listOf(callerId, receiverId).sorted().joinToString("__"),
        "senderId" to callerId, "senderName" to callerName, "receiverId" to receiverId,
        "kind" to "call_log", "text" to logText, "callMode" to mode,
        "callStatus" to if (connected) "connected" else "missed",
        "durationSec" to duration, "time" to clock, "createdAt" to now,
        "deletedFor" to emptyList<String>(), "deletedForEveryone" to false
    )
    db.collection("messages").document("callmsg_" + callId).set(callMessage, SetOptions.merge()).await()
}
