package com.alamin7ah.duotalk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun NativeIncomingCallPrompt(name: String, userId: String, video: Boolean, onAnswer: () -> Unit, onDecline: () -> Unit) {
    var photoUrl by remember(userId) { mutableStateOf("") }
    LaunchedEffect(userId) {
        runCatching { photoUrl = FirebaseFirestore.getInstance().collection("users").document(userId).get().await().getString("photoURL").orEmpty() }
    }
    Column(Modifier.fillMaxSize().background(Color(0xFF080B0A)).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        NativeAvatar(name, photoUrl, 112.dp)
        Spacer(Modifier.height(24.dp))
        Text(name, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("@" + userId, color = Color.White.copy(alpha = .65f))
        Spacer(Modifier.height(12.dp))
        Text(if (video) "Incoming video call" else "Incoming audio call", color = Color.White.copy(alpha = .8f))
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FloatingActionButton(onClick = onDecline, containerColor = Color(0xFFE53935), contentColor = Color.White) {
                    Icon(Icons.Default.CallEnd, "Decline")
                }
                Spacer(Modifier.height(8.dp))
                Text("Decline", color = Color.White)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FloatingActionButton(onClick = onAnswer, containerColor = Color(0xFF20B86B), contentColor = Color.White) {
                    Icon(Icons.Default.Call, "Answer")
                }
                Spacer(Modifier.height(8.dp))
                Text("Answer", color = Color.White)
            }
        }
        Spacer(Modifier.height(36.dp))
    }
}
