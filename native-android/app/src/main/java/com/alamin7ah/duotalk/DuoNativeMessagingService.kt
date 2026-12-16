package com.alamin7ah.duotalk

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class DuoNativeMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val userId = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.claims?.get("userId") as? String
                if (!userId.isNullOrBlank()) {
                    FirebaseFirestore.getInstance().collection("users").document(userId)
                        .collection("private").document("push")
                        .set(mapOf("fcmTokens" to FieldValue.arrayUnion(token), "updatedAt" to System.currentTimeMillis()),
                            com.google.firebase.firestore.SetOptions.merge()).await()
                }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val type = data["type"] ?: return
        val channelId = if (type == "call") "duo_calls" else "duo_messages"
        val title = data["senderName"] ?: "Duo Talk"
        val body = data["preview"] ?: if (type == "call") "Incoming call" else "New message"
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = if (type == "call") "Incoming calls" else "Messages"
            val importance = if (type == "call") NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_HIGH
            manager.createNotificationChannel(NotificationChannel(channelId, name, importance))
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("duo_type", type)
            putExtra("duo_sender_id", data["senderId"])
            putExtra("duo_message_id", data["messageId"])
            putExtra("duo_call_id", data["callId"])
        }
        val pending = PendingIntent.getActivity(this, (data["messageId"] ?: data["callId"] ?: title).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(if (type == "call") NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(type != "call")
            .setOngoing(type == "call")
            .setContentIntent(pending)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify((data["messageId"] ?: data["callId"] ?: title).hashCode(), notification) }
    }
}
