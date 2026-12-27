@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.alamin7ah.duotalk

import android.util.Base64
import android.Manifest
import android.media.MediaPlayer
import android.widget.VideoView
import android.widget.MediaController
import android.content.pm.PackageManager
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.AttachFile
import androidx.core.content.ContextCompat
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Image
import androidx.compose.foundation.border
import coil.compose.AsyncImage
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class NativeThread(
    val id: String, val name: String, val preview: String, val time: Long,
    val groupId: String? = null, val photoUrl: String = "",
    val followersCount: Int = 0, val followersCountVisible: Boolean = true,
    val online: Boolean = false, val followingCount: Int = 0,
    val friendsCount: Int = 0, val followingCountVisible: Boolean = true,
    val verified: Boolean = false
)
@Composable
internal fun NativeAvatar(name: String, photoUrl: String, size: Dp, modifier: Modifier = Modifier, online: Boolean = false) {
    val bitmap = remember(photoUrl) {
        runCatching {
            if (photoUrl.startsWith("data:image/")) {
                val bytes = Base64.decode(photoUrl.substringAfter(","), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } else null
        }.getOrNull()
    }
    Box(modifier.size(size).clip(CircleShape).background(Color(0xFFE7F0FF)), contentAlignment = Alignment.Center) {
        if (photoUrl.startsWith("https://")) AsyncImage(model = photoUrl, contentDescription = "$name profile photo", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(name.take(1).uppercase(), color = Color(0xFF1877F2), fontWeight = FontWeight.Bold)
        if (online) Box(Modifier.align(Alignment.BottomEnd).size((size.value * .24f).dp).clip(CircleShape).background(Color(0xFF22C55E)).padding(1.dp))
    }
}

private data class NativeLine(
    val id: String, val sender: String, val text: String, val time: Long,
    val kind: String = "text", val photoData: String = "", val delivery: String = "sent",
    val audioData: String = "", val videoData: String = "", val fileData: String = "",
    val fileName: String = "", val fileMime: String = "", val duration: String = "",
    val replyPreview: String = ""
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NativeMainHome(name: String, userId: String, dark: Boolean, incomingCallId: String?, openPeerId: String?, openGroupId: String?, redialPeerId: String?, openCalls: Boolean, replyPeerId: String?, replyGroupId: String?, replyText: String?, onIncomingHandled: () -> Unit, onTheme: () -> Unit, onLogout: () -> Unit) {
    val db = remember { FirebaseFirestore.getInstance() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val chatNamePrefs = remember { context.getSharedPreferences("duotalk_chat_preferences", 0) }
    var tab by remember { mutableIntStateOf(if (openCalls) 2 else 0) }
    var viewingOwnProfile by remember { mutableStateOf(false) }
    var viewingPeerProfile by remember { mutableStateOf<NativeThread?>(null) }
    var threads by remember { mutableStateOf<List<NativeThread>>(emptyList()) }
    var archivedThreads by remember { mutableStateOf<List<NativeThread>>(emptyList()) }
    var showArchivedChats by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<NativeThread?>(null) }
    var showCreateGroup by remember { mutableStateOf(false) }
    var selectedThreadForMenu by remember { mutableStateOf<NativeThread?>(null) }
    var callingPeer by remember { mutableStateOf<NativeThread?>(null) }
    var callingVideo by remember { mutableStateOf(false) }
    var pendingIncomingId by remember { mutableStateOf<String?>(incomingCallId) }
    var incomingPrompt by remember { mutableStateOf<NativeThread?>(null) }
    var incomingPromptId by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var searchVisible by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var featureFlags by remember { mutableStateOf(mapOf("chat" to true, "calls" to true, "discover" to true, "secretBox" to false, "vip" to false, "banners" to false)) }

    // Sync native clients with the same live admin controls used by the web app.
    DisposableEffect(userId) {
        val configListener = db.collection("appConfig").document("global").addSnapshotListener { snapshot, error ->
            if (error == null) {
                val configured = snapshot?.get("features") as? Map<*, *>
                if (configured != null) {
                    val defaults = mapOf("chat" to true, "calls" to true, "discover" to true, "secretBox" to false, "vip" to false, "banners" to false)
                    featureFlags = defaults.mapValues { (key, default) -> configured[key] as? Boolean ?: default }
                }
            }
        }
        val adminListener = db.collection("adminUserControls").document(userId).addSnapshotListener { snapshot, error ->
            if (error == null && snapshot?.exists() == true &&
                (snapshot.getBoolean("adminBlocked") == true || snapshot.getBoolean("adminDeleted") == true)) {
                onLogout()
            }
        }
        onDispose { configListener.remove(); adminListener.remove() }
    }

    suspend fun refresh() {
        val profile = db.collection("users").document(userId).get().await()
        val archived = (profile.get("archivedChats") as? List<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
        val ids = linkedSetOf<String>()
        (profile.get("chatList") as? List<*>)?.filterIsInstance<String>()?.forEach { if (it != userId) ids.add(it) }
        val sent = db.collection("messages").whereEqualTo("senderId", userId).get().await()
        val received = db.collection("messages").whereEqualTo("receiverId", userId).get().await()
        val recent = mutableMapOf<String, Pair<String, Long>>()
        (sent.documents + received.documents).forEach { doc ->
            if (doc.getBoolean("isGroup") == true || !doc.getString("groupId").isNullOrBlank()) return@forEach
            val sender = doc.getString("senderId") ?: return@forEach
            val receiver = doc.getString("receiverId") ?: return@forEach
            val peer = if (sender == userId) receiver else sender
            if (peer.isBlank() || peer == userId) return@forEach
            ids.add(peer)
            val time = doc.getLong("createdAt") ?: 0L
            val kind = doc.getString("kind") ?: "text"
            val preview = doc.getString("text")?.takeIf { it.isNotBlank() } ?: when (kind) {
                "photo" -> "Photo"
                "image" -> "Photo"
                "video" -> "Video"
                "voice" -> "Voice message"
                "file" -> doc.getString("fileName")?.takeIf { it.isNotBlank() } ?: "File"
                "call_log" -> "Call"
                else -> "Message"
            }
            if (recent[peer] == null || time > recent[peer]!!.second) recent[peer] = preview to time
        }
        val result = mutableListOf<NativeThread>()
        val archivedResult = mutableListOf<NativeThread>()
        ids.forEach { id ->
            val p = db.collection("users").document(id).get().await()
            if (p.exists()) {
                val item = NativeThread(id, p.getString("name") ?: id, recent[id]?.first ?: "Tap to start chatting", recent[id]?.second ?: 0L, photoUrl = p.getString("photoURL") ?: "", online = p.getBoolean("online") == true)
                if (id in archived) archivedResult.add(item) else result.add(item)
            }
        }
        val groupSnap = db.collection("groups").whereArrayContains("memberIds", userId).get().await()
        groupSnap.documents.forEach { group ->
            val threadId = "group_" + group.id
            val item = NativeThread(threadId, group.getString("name") ?: "Group", group.getString("lastMessage") ?: "Group conversation", group.getLong("lastMessageAt") ?: 0L, group.id, group.getString("photoURL") ?: "", online = false)
            if (threadId in archived) archivedResult.add(item) else result.add(item)
        }
        threads = result.sortedByDescending { it.time }
        archivedThreads = archivedResult.sortedByDescending { it.time }
        loading = false
    }

    // Refresh Discover counts and verification badges immediately after admin edits.
    DisposableEffect(userId) {
        val adminControlsListener = db.collection("adminUserControls").addSnapshotListener { _, error ->
            if (error == null) scope.launch { runCatching { refresh() } }
        }
        onDispose { adminControlsListener.remove() }
    }

    LaunchedEffect(openCalls) {
        if (openCalls) { tab = 2; onIncomingHandled() }
    }
    LaunchedEffect(replyPeerId, replyGroupId, replyText, userId) {
        val reply = replyText?.trim().orEmpty()
        if (reply.isNotBlank() && (!replyPeerId.isNullOrBlank() || !replyGroupId.isNullOrBlank())) {
            runCatching {
                val isGroup = !replyGroupId.isNullOrBlank()
                val peer = if (isGroup) replyGroupId!! else replyPeerId!!
                val room = if (isGroup) "group_" + peer else listOf(userId, peer).sorted().joinToString("__")
                val targetName = if (isGroup) db.collection("groups").document(peer).get().await().getString("name") ?: "Group"
                    else db.collection("users").document(peer).get().await().getString("name") ?: peer
                val now = System.currentTimeMillis()
                val id = "m_" + now + "_" + (1000..9999).random()
                val payload = hashMapOf<String, Any?>(
                    "id" to id, "roomKey" to room, "senderId" to userId, "senderName" to name,
                    "receiverId" to if (isGroup) "" else peer, "isGroup" to isGroup,
                    "groupId" to if (isGroup) peer else null, "groupName" to if (isGroup) targetName else "",
                    "kind" to "text", "text" to reply, "deliveryStatus" to "sent",
                    "deliveredAt" to null, "seenAt" to null, "deletedFor" to emptyList<String>(),
                    "deletedForEveryone" to false, "editedAt" to null,
                    "time" to SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(now)), "createdAt" to now
                )
                db.collection("messages").document(id).set(payload).await()
                if (isGroup) db.collection("groups").document(peer).set(mapOf("lastMessage" to reply, "lastMessageAt" to now), com.google.firebase.firestore.SetOptions.merge()).await()
                else db.collection("users").document(userId).set(mapOf("chatList" to FieldValue.arrayUnion(peer)), com.google.firebase.firestore.SetOptions.merge()).await()
                val token = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token
                if (!token.isNullOrBlank()) withContext(Dispatchers.IO) {
                    val body = JSONObject().put("kind", "message").put("documentId", id).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                    val request = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/notify").header("Authorization", "Bearer " + token).post(body).build()
                    OkHttpClient().newCall(request).execute().close()
                }
                active = NativeThread(if (isGroup) "group_" + peer else peer, targetName, reply, now, if (isGroup) peer else null)
            }
            onIncomingHandled()
        }
    }
    LaunchedEffect(redialPeerId, userId) {
        if (!redialPeerId.isNullOrBlank()) {
            runCatching {
                val profile = db.collection("users").document(redialPeerId).get().await()
                if (profile.exists()) {
                    callingPeer = NativeThread(redialPeerId, profile.getString("name") ?: redialPeerId, "Redial", 0L)
                    callingVideo = false
                }
            }
            onIncomingHandled()
        }
    }
    LaunchedEffect(openPeerId, openGroupId, userId) {
        if (!openGroupId.isNullOrBlank()) {
            runCatching {
                val group = db.collection("groups").document(openGroupId).get().await()
                if (group.exists()) active = NativeThread("group_" + openGroupId, group.getString("name") ?: "Group", "Group conversation", group.getLong("lastMessageAt") ?: 0L, openGroupId)
            }
            onIncomingHandled()
        } else if (!openPeerId.isNullOrBlank()) {
            runCatching {
                val profile = db.collection("users").document(openPeerId).get().await()
                if (profile.exists()) active = NativeThread(openPeerId, profile.getString("name") ?: openPeerId, "Message", 0L)
            }
            onIncomingHandled()
        }
    }
    LaunchedEffect(incomingCallId, userId) {
        if (!incomingCallId.isNullOrBlank()) {
            runCatching {
                val call = db.collection("callSessions").document(incomingCallId).get().await()
                val createdAt = call.getLong("createdAt") ?: 0L
                val isCurrentIncomingCall =
                    call.exists() &&
                    call.getString("status") == "ringing" &&
                    call.getString("receiverId") == userId &&
                    createdAt >= System.currentTimeMillis() - 120_000L
                if (isCurrentIncomingCall) {
                    val callerId = call.getString("callerId") ?: return@runCatching
                    val profile = db.collection("users").document(callerId).get().await()
                    callingPeer = NativeThread(callerId, profile.getString("name") ?: callerId, "Incoming call", createdAt)
                    callingVideo = (call.getString("mode") ?: "").contains("video", true)
                    pendingIncomingId = incomingCallId
                }
            }
            onIncomingHandled()
        }
    }
    LaunchedEffect(userId) {
        runCatching { refresh() }.onFailure { loading = false }
        runCatching {
            val token = FirebaseMessaging.getInstance().token.await()
            db.collection("users").document(userId).collection("private").document("push")
                .set(mapOf("fcmTokens" to FieldValue.arrayUnion(token), "updatedAt" to System.currentTimeMillis()),
                    com.google.firebase.firestore.SetOptions.merge()).await()
        }
    }
    DisposableEffect(userId) {
        val l1 = db.collection("messages").whereEqualTo("senderId", userId).addSnapshotListener { _, _ -> scope.launch { runCatching { refresh() } } }
        val l2 = db.collection("messages").whereEqualTo("receiverId", userId).addSnapshotListener { _, _ -> scope.launch { runCatching { refresh() } } }
        onDispose { l1.remove(); l2.remove() }
    }
    DisposableEffect(userId) {
        val groups = db.collection("groups").whereArrayContains("memberIds", userId).addSnapshotListener { _, _ ->
            scope.launch { runCatching { refresh() } }
        }
        onDispose { groups.remove() }
    }
    DisposableEffect(userId) {
        val calls = db.collection("callSessions").whereEqualTo("receiverId", userId).addSnapshotListener { snap, _ ->
            // Ignore stale ringing documents left behind by an interrupted/older session.
            // Only a newly-created call addressed to this signed-in user may open the call UI.
            val cutoff = System.currentTimeMillis() - 120_000L
            val ringing = snap?.documents?.firstOrNull {
                it.getString("status") == "ringing" &&
                    (it.getLong("createdAt") ?: 0L) >= cutoff &&
                    it.getString("receiverId") == userId
            }
            if (ringing != null && callingPeer == null && incomingPrompt == null) {
                val id = ringing.id
                scope.launch {
                    runCatching {
                        val callerId = ringing.getString("callerId") ?: return@runCatching
                        val profile = db.collection("users").document(callerId).get().await()
                        incomingPromptId = id
                        incomingPrompt = NativeThread(callerId, profile.getString("name") ?: callerId, "Incoming call", ringing.getLong("createdAt") ?: 0L)
                        callingVideo = (ringing.getString("mode") ?: "").contains("video", true)
                    }
                }
            } else if (ringing == null && incomingPromptId != null) {
                incomingPrompt = null
                incomingPromptId = null
            }
        }
        onDispose { calls.remove() }
    }
    if (incomingPrompt != null) {
        NativeIncomingCallPrompt(incomingPrompt!!.name, incomingPrompt!!.id, callingVideo,
            onAnswer = { callingPeer = incomingPrompt; pendingIncomingId = incomingPromptId; incomingPrompt = null; incomingPromptId = null },
            onDecline = {
                val id = incomingPromptId
                scope.launch {
                    if (!id.isNullOrBlank()) runCatching {
                        val callDoc = db.collection("callSessions").document(id).get().await()
                        val callData = callDoc.data ?: emptyMap<String, Any>()
                        val caller = callData["callerId"] as? String ?: incomingPrompt?.id ?: return@runCatching
                        val receiver = callData["receiverId"] as? String ?: userId
                        val mode = callData["mode"] as? String ?: if (callingVideo) "Video Call" else "Audio Call"
                        db.collection("callSessions").document(id).set(mapOf("status" to "declined", "endedAt" to System.currentTimeMillis()), com.google.firebase.firestore.SetOptions.merge()).await()
                        runCatching { recordNativeCallHistory(db, id, caller, receiver, mode, null) }
                        val token = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token
                        if (!token.isNullOrBlank()) withContext(Dispatchers.IO) {
                            val payload = JSONObject().put("kind", "call_cancel").put("documentId", id).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                            val request = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/notify").header("Authorization", "Bearer " + token).post(payload).build()
                            OkHttpClient().newCall(request).execute().close()
                        }
                    }
                    incomingPrompt = null; incomingPromptId = null
                }
            })
        return
    }
    if (callingPeer != null) {
        NativeCallUi(userId, callingPeer!!.id, callingPeer!!.name, callingVideo, pendingIncomingId) { callingPeer = null; pendingIncomingId = null; onIncomingHandled() }
        return
    }
    if (active != null) {
        NativeThreadScreen(userId, name, active!!, onBack = { active = null }, onCall = { video -> callingPeer = active; callingVideo = video })
        return
    }
    val labels = listOf("Home", "Discover", "Calls", "Settings")
    Scaffold(
        containerColor = DuoTheme.BackgroundTop,
        topBar = {
            Surface(color = Color.White, shadowElevation = 1.dp) {
                Row(
                    Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = androidx.compose.ui.res.painterResource(R.drawable.duotalk_logo),
                        contentDescription = "Duo Talk logo",
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(Modifier.width(9.dp))
                    Text("Duo ", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = DuoTheme.Navy)
                    Text("Talk", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = DuoTheme.Primary)
                    Spacer(Modifier.weight(1f))
                    Surface(
                        modifier = Modifier.size(46.dp).clickable { tab = 3 },
                        shape = CircleShape,
                        color = Color(0xFFF1F7FF),
                        border = androidx.compose.foundation.BorderStroke(1.dp, DuoTheme.Border)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings", tint = DuoTheme.Navy, modifier = Modifier.size(25.dp))
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(color = Color.White, shadowElevation = 12.dp) {
                Row(
                    Modifier.fillMaxWidth().height(72.dp).navigationBarsPadding(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val navIcons = listOf(Icons.Default.Home, Icons.Default.Explore, Icons.Default.Call, Icons.Default.Settings)
                    labels.forEachIndexed { index, label ->
                        val enabled = when (index) { 0 -> featureFlags["chat"] != false; 1 -> featureFlags["discover"] != false; 2 -> featureFlags["calls"] != false; else -> true }
                        Column(
                            Modifier.weight(1f).fillMaxHeight().clickable(enabled = enabled) { tab = index },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(navIcons[index], contentDescription = label, tint = if (tab == index) DuoTheme.Primary else DuoTheme.Secondary, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.height(4.dp))
                            Text(label, fontSize = 11.sp, fontWeight = if (tab == index) FontWeight.SemiBold else FontWeight.Medium, color = if (tab == index) DuoTheme.Primary else DuoTheme.Secondary)
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.width(54.dp).height(3.dp).clip(RoundedCornerShape(3.dp)).background(if (tab == index) DuoTheme.Primary else Color.Transparent))
                        }
                    }
                }
            }
        }
    ) { pad ->
        if (viewingPeerProfile != null) {
        val viewed = viewingPeerProfile!!
        NativePublicProfile(viewed.id, viewed.name, onBack = { viewingPeerProfile = null }, viewerId = userId, editable = false, onMessage = { viewingPeerProfile = null; active = viewed })
    } else when (tab) {
            0 -> if (featureFlags["chat"] == false) EmptyNative("Chats are temporarily unavailable", "This feature is currently disabled by Duo Talk Admin.") else
                Box(
                    Modifier.fillMaxSize().background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(Color(0xFFF1F8FF), Color(0xFFE8F4FF), Color(0xFFF4FAFF))
                        )
                    ).padding(pad)
                ) {
                    Column(Modifier.fillMaxSize().padding(horizontal = 11.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Messages", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = DuoTheme.Navy)
                            Spacer(Modifier.weight(1f))
                            Surface(
                                modifier = Modifier.size(48.dp).clickable { searchVisible = !searchVisible; if (!searchVisible) search = "" },
                                shape = CircleShape,
                                color = Color(0xFFF7FBFF),
                                border = androidx.compose.foundation.BorderStroke(1.dp, DuoTheme.Border),
                                shadowElevation = 1.dp
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Search, contentDescription = "Search chats", tint = DuoTheme.Primary, modifier = Modifier.size(27.dp))
                                }
                            }
                        }
                        if (searchVisible) {
                            OutlinedTextField(
                                value = search.trim(),
                                onValueChange = { search = it },
                                modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                                placeholder = { Text("Search chats", color = DuoTheme.Secondary) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = DuoTheme.Navy,
                                    unfocusedTextColor = DuoTheme.Navy,
                                    focusedBorderColor = DuoTheme.Primary,
                                    unfocusedBorderColor = DuoTheme.Border
                                )
                            )
                        }
                        Text(
                            "STORY BOX",
                            modifier = Modifier.padding(top = 8.dp, bottom = 7.dp),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = 1.0.sp, color = DuoTheme.Section
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 11.dp),
                            shape = RoundedCornerShape(25.dp),
                            color = Color.White,
                            border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFFB9CCDF)),
                            shadowElevation = 1.dp
                        ) {
                            NativeStories(userId)
                        }
                        Text(
                            "CHAT LIST",
                            modifier = Modifier.padding(top = 1.dp, bottom = 8.dp),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = 1.0.sp, color = DuoTheme.Section
                        )
                        if (loading) {
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = DuoTheme.Primary)
                            }
                        } else if (threads.isEmpty()) {
                            Surface(
                                Modifier.fillMaxWidth().weight(1f),
                                shape = RoundedCornerShape(23.dp),
                                color = Color.White,
                                border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFFB9CCDF))
                            ) {
                                Box(Modifier.fillMaxWidth().padding(22.dp), contentAlignment = Alignment.Center) {
                                    Text("No chats yet", color = DuoTheme.Secondary, fontSize = 14.sp)
                                }
                            }
                        } else androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                            isRefreshing = refreshing,
                            onRefresh = { scope.launch { refreshing = true; runCatching { refresh() }; refreshing = false } },
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 88.dp)
                            ) {
                                items(
                                    threads.filter { it.name.contains(search.trim(), true) || it.id.contains(search.trim(), true) },
                                    key = { it.id }
                                ) { thread ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().combinedClickable(
                                            onClick = { active = thread },
                                            onLongClick = { selectedThreadForMenu = thread }
                                        ),
                                        shape = RoundedCornerShape(23.dp),
                                        color = Color.White,
                                        border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFFB9CCDF)),
                                        shadowElevation = 1.dp
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            NativeAvatar(thread.name, thread.photoUrl, 54.dp, online = thread.online)
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                val localNickname = if (thread.groupId == null) chatNamePrefs.getString("nickname_${userId}_${thread.id}", "").orEmpty() else ""
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        localNickname.ifBlank { thread.name },
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 15.sp,
                                                        color = DuoTheme.Navy,
                                                        maxLines = 1
                                                    )
                                                    if (thread.verified) {
                                                        Spacer(Modifier.width(5.dp))
                                                        Surface(shape = CircleShape, color = DuoTheme.Verified, modifier = Modifier.size(17.dp)) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Text("✓", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                            }
                                                        }
                                                    }
                                                }
                                                Spacer(Modifier.height(4.dp))
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (thread.preview.contains("Missed", true)) {
                                                        Icon(Icons.Default.Call, contentDescription = null, tint = DuoTheme.Secondary, modifier = Modifier.size(13.dp))
                                                        Spacer(Modifier.width(4.dp))
                                                    } else {
                                                        Icon(Icons.Default.Done, contentDescription = null, tint = DuoTheme.Inactive, modifier = Modifier.size(14.dp))
                                                        Spacer(Modifier.width(3.dp))
                                                    }
                                                    Text(thread.preview, color = DuoTheme.Secondary, maxLines = 1, fontSize = 12.sp)
                                                }
                                            }
                                            Text(
                                                if (thread.online) "online" else "last seen recently",
                                                color = DuoTheme.Secondary,
                                                fontSize = 10.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 17.dp).size(58.dp).clickable { tab = 1 },
                        shape = CircleShape,
                        color = DuoTheme.Primary,
                        shadowElevation = 5.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, contentDescription = "New message", tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                    }
                }
            1 -> if (featureFlags["discover"] == false) EmptyNative("Discover is temporarily unavailable", "This feature is currently disabled by Duo Talk Admin.") else NativeDiscover(userId, onOpen = { active = it }, onViewProfile = { viewingPeerProfile = it })
            2 -> if (featureFlags["calls"] == false) EmptyNative("Calls are temporarily unavailable", "This feature is currently disabled by Duo Talk Admin.") else NativeCalls(userId, onOpen = { active = it }, onCall = { peer, video -> callingPeer = peer; callingVideo = video })
            else -> if (viewingOwnProfile) NativePublicProfile(userId, name, onBack = { viewingOwnProfile = false }) else NativeProfile(userId, name, onLogout, pad, onViewProfile = { viewingOwnProfile = true })
        }
    }
    if (showArchivedChats) AlertDialog(
        onDismissRequest = { showArchivedChats = false },
        title = { Text("Archived chats") },
        text = {
            if (archivedThreads.isEmpty()) Text("No archived chats.")
            else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(archivedThreads, key = { it.id }) { thread ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        NativeAvatar(thread.name, thread.photoUrl, 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f).clickable {
                            showArchivedChats = false
                            active = thread
                        }) {
                            Text(thread.name, fontWeight = FontWeight.SemiBold)
                            Text(thread.preview, fontSize = 11.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    db.collection("users").document(userId).update("archivedChats", FieldValue.arrayRemove(thread.id)).await()
                                    archivedThreads = archivedThreads.filterNot { it.id == thread.id }
                                    threads = (threads + thread).sortedByDescending { it.time }
                                }.onFailure { }
                            }
                        }) { Text("Unarchive") }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = { showArchivedChats = false }) { Text("Close") } }
    )
    if (showCreateGroup) NativeCreateGroupDialog(userId, onDismiss = { showCreateGroup = false }, onCreated = { group ->
        showCreateGroup = false
        active = group
    })
    if (selectedThreadForMenu != null) {
        val target = selectedThreadForMenu!!
        AlertDialog(
            onDismissRequest = { selectedThreadForMenu = null },
            title = { Text(target.name) },
            text = { Text("Hide this conversation from your chat list?") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching {
                            db.collection("users").document(userId).set(
                                mapOf("archivedChats" to FieldValue.arrayUnion(target.id)),
                                com.google.firebase.firestore.SetOptions.merge()
                            ).await()
                            refresh()
                        }
                        selectedThreadForMenu = null
                    }
                }) { Text("Archive chat") }
            },
            dismissButton = { TextButton(onClick = { selectedThreadForMenu = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun NativeCreateGroupDialog(userId: String, onDismiss: () -> Unit, onCreated: (NativeThread) -> Unit) {
    val db = remember { FirebaseFirestore.getInstance() }
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var people by remember { mutableStateOf<List<NativeThread>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(userId) {
        runCatching {
            val me = db.collection("users").document(userId).get().await()
            val following = (me.get("following") as? List<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
            val snap = db.collection("users").get().await()
            people = snap.documents.mapNotNull { doc ->
                val id = doc.getString("userId") ?: doc.id
                val followsMe = (doc.get("following") as? List<*>)?.contains(userId) == true
                if (id == userId || id !in following || !followsMe) null
                else NativeThread(id, doc.getString("name") ?: id, "", 0L, photoUrl = doc.getString("photoURL") ?: "")
            }
        }.onFailure { error = it.localizedMessage ?: "Could not load contacts" }
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create group") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Group name") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                Text("Choose members", fontWeight = FontWeight.SemiBold)
                if (loading) CircularProgressIndicator()
                else LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    items(people, key = { it.id }) { person ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = person.id in selected, onCheckedChange = { checked ->
                                selected = if (checked) selected + person.id else selected - person.id
                            })
                            Column {
                                Text(person.name)
                                Text("@" + person.id, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && name.trim().isNotEmpty() && selected.isNotEmpty(), onClick = {
                saving = true
                scope.launch {
                    try {
                        val now = System.currentTimeMillis()
                        val members = (listOf(userId) + selected).distinct()
                        val ref = db.collection("groups").add(mapOf(
                            "name" to name.trim().take(48), "creatorId" to userId,
                            "adminIds" to listOf(userId), "memberIds" to members,
                            "createdAt" to now, "updatedAt" to now,
                            "lastMessage" to "", "lastMessageAt" to now
                        )).await()
                        onCreated(NativeThread("group_" + ref.id, name.trim(), "Group created", now, ref.id))
                    } catch (e: Exception) { error = e.localizedMessage ?: "Could not create group" }
                    finally { saving = false }
                }
            }) { if (saving) CircularProgressIndicator(Modifier.size(18.dp)) else Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private suspend fun validateNativeChatAccess(db: FirebaseFirestore, userId: String, peer: NativeThread) {
    if (peer.groupId != null) {
        val group = db.collection("groups").document(peer.groupId).get().await()
        val members = (group.get("memberIds") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
        require(group.exists() && userId in members) { "You are no longer a member of this group." }
    } else {
        val mine = db.collection("users").document(userId).get().await()
        val other = db.collection("users").document(peer.id).get().await()
        require(other.exists()) { "This user is no longer available." }
        val blockedByMe = (mine.get("blockedUsers") as? List<*>)?.contains(peer.id) == true
        val blockedByPeer = (other.get("blockedUsers") as? List<*>)?.contains(userId) == true
        require(!blockedByMe && !blockedByPeer) { "Messaging is unavailable because one account has blocked the other." }
    }
}

@Composable
private fun NativeThreadScreen(userId: String, ownName: String, peer: NativeThread, onBack: () -> Unit, onCall: (Boolean) -> Unit) {
    val db = remember { FirebaseFirestore.getInstance() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val room = remember(userId, peer.id, peer.groupId) { peer.groupId?.let { "group_" + it } ?: listOf(userId, peer.id).sorted().joinToString("__") }
    var messages by remember { mutableStateOf<List<NativeLine>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var editingMessageId by remember { mutableStateOf<String?>(null) }
    var replyingMessage by remember { mutableStateOf<NativeLine?>(null) }
    var selectedMessage by remember { mutableStateOf<NativeLine?>(null) }
    var showForwardDialog by remember { mutableStateOf(false) }
    var forwardingMessage by remember { mutableStateOf<NativeLine?>(null) }
    var forwardTargets by remember { mutableStateOf<List<NativeThread>>(emptyList()) }
    var forwardLoading by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showChatSettings by remember { mutableStateOf(false) }
    var chatMuted by remember { mutableStateOf(false) }
    var chatBlocked by remember { mutableStateOf(false) }
    var chatNickname by remember { mutableStateOf("") }
    var nicknameDraft by remember { mutableStateOf("") }
    var showGroupMembers by remember { mutableStateOf(false) }
    var groupMemberRows by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var groupAdmin by remember { mutableStateOf(false) }
    var showAttachmentMenu by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var playingMessageId by remember { mutableStateOf<String?>(null) }
    var audioPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var saveData by remember { mutableStateOf("") }
    var saveName by remember { mutableStateOf("Shared file") }
    val voiceRecorder = remember { NativeVoiceRecorder(context) }
    val chatPrefs = remember(userId, peer.id) { context.getSharedPreferences("duotalk_chat_preferences", 0) }
    val nicknameKey = remember(userId, peer.id) { "nickname_${userId}_${peer.id}" }

    LaunchedEffect(userId, peer.id, peer.groupId) {
        if (peer.groupId == null) {
            runCatching {
                val mine = db.collection("users").document(userId).get().await()
                chatMuted = (mine.get("mutedUsers") as? List<*>)?.contains(peer.id) == true
                chatBlocked = (mine.get("blockedUsers") as? List<*>)?.contains(peer.id) == true
                chatNickname = chatPrefs.getString(nicknameKey, "").orEmpty()
                nicknameDraft = chatNickname
            }
        }
    }

    suspend fun sendMedia(kind: String, data: String, fileName: String = "", fileMime: String = "", duration: String = "") {
        validateNativeChatAccess(db, userId, peer)
        val now = System.currentTimeMillis()
        val id = "m_" + now + "_" + (1000..9999).random()
        val label = when (kind) { "photo" -> "Photo"; "video" -> "Video"; "voice" -> "Voice message"; "file" -> fileName.ifBlank { "File" }; else -> kind }
        val payload = hashMapOf<String, Any?>(
            "id" to id, "roomKey" to room, "senderId" to userId, "senderName" to ownName,
            "receiverId" to if (peer.groupId == null) peer.id else "",
            "isGroup" to (peer.groupId != null), "groupId" to peer.groupId,
            "groupName" to if (peer.groupId != null) peer.name else "",
            "kind" to kind, "text" to "", "deliveryStatus" to "sent",
            "deliveredAt" to null, "seenAt" to null, "deletedFor" to emptyList<String>(),
            "deletedForEveryone" to false, "editedAt" to null,
            "replyPreview" to (replyingMessage?.text?.takeIf { it.isNotBlank() } ?: replyingMessage?.let { if (it.kind == "voice") "Voice message" else "Media" } ?: ""),
            "time" to SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(now)), "createdAt" to now
        )
        when (kind) {
            "photo" -> payload["photoData"] = data
            "video" -> { payload["videoData"] = data; payload["fileMime"] = fileMime }
            "voice" -> { payload["audioData"] = data; payload["duration"] = duration }
            "file" -> { payload["fileData"] = data; payload["fileName"] = fileName; payload["fileMime"] = fileMime }
        }
        db.collection("messages").document(id).set(payload).await()
        if (peer.groupId == null) {
            db.collection("users").document(userId).set(mapOf("chatList" to FieldValue.arrayUnion(peer.id)), com.google.firebase.firestore.SetOptions.merge()).await()
        } else {
            db.collection("groups").document(peer.groupId).set(mapOf("lastMessage" to label, "lastMessageAt" to now), com.google.firebase.firestore.SetOptions.merge()).await()
        }
        replyingMessage = null
        val token = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token
        if (!token.isNullOrBlank()) withContext(Dispatchers.IO) {
            val body = JSONObject().put("kind", "message").put("documentId", id).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/notify").header("Authorization", "Bearer " + token).post(body).build()
            OkHttpClient().newCall(request).execute().close()
        }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            sending = true
            try { val photo = withContext(Dispatchers.IO) { compressNativePhoto(context, uri) }; sendMedia("photo", photo) }
            catch (e: Exception) { error = e.localizedMessage ?: "Photo could not be sent" }
            finally { sending = false }
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            sending = true
            try {
                val mime = context.contentResolver.getType(uri) ?: "video/mp4"
                val data = withContext(Dispatchers.IO) { readNativeDataUrl(context, uri, 650000) }
                sendMedia("video", data, fileMime = mime)
            } catch (e: Exception) { error = e.localizedMessage ?: "Video could not be sent" }
            finally { sending = false }
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            sending = true
            try {
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val name = nativeDisplayName(context, uri)
                val data = withContext(Dispatchers.IO) { readNativeDataUrl(context, uri, 500000) }
                sendMedia("file", data, fileName = name, fileMime = mime)
            } catch (e: Exception) { error = e.localizedMessage ?: "File could not be sent" }
            finally { sending = false }
        }
    }
    val startRecording: () -> Unit = {
        runCatching { voiceRecorder.start(); isRecording = true; error = "" }
            .onFailure { error = it.localizedMessage ?: "Could not start voice recording" }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else error = "Microphone permission is required to record voice messages"
    }
    val saveFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val bytes = Base64.decode(saveData.substringAfter(","), Base64.DEFAULT)
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
            }.onFailure { error = it.localizedMessage ?: "Could not save file" }
        }
    }

    DisposableEffect(room) {
        val registration: ListenerRegistration = db.collection("messages").whereEqualTo("roomKey", room)
            .addSnapshotListener { snap, ex ->
                if (ex != null) error = ex.localizedMessage ?: "Unable to load messages"
                else messages = snap?.documents.orEmpty().mapNotNull { doc ->
                    if (doc.getBoolean("deletedForEveryone") == true) return@mapNotNull null
                    if ((doc.get("deletedFor") as? List<*>)?.contains(userId) == true) return@mapNotNull null
                    val senderId = doc.getString("senderId") ?: ""
                    if (senderId != userId && doc.getLong("seenAt") == null) {
                        doc.reference.update(mapOf("deliveryStatus" to "seen", "deliveredAt" to (doc.getLong("deliveredAt") ?: System.currentTimeMillis()), "seenAt" to System.currentTimeMillis()))
                    }
                    NativeLine(
                        doc.id, senderId, doc.getString("text") ?: "", doc.getLong("createdAt") ?: 0L,
                        doc.getString("kind") ?: "text", doc.getString("photoData") ?: "",
                        doc.getString("deliveryStatus") ?: "sent", doc.getString("audioData") ?: "",
                        doc.getString("videoData") ?: "", doc.getString("fileData") ?: "",
                        doc.getString("fileName") ?: "", doc.getString("fileMime") ?: "",
                        doc.getString("duration") ?: "", doc.getString("replyPreview") ?: ""
                    )
                }
            }
        onDispose { registration.remove() }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { audioPlayer?.release() }
            audioPlayer = null
            voiceRecorder.cancel()
        }
    }

    Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF07543F), Color(0xFF16865F), Color(0xFF70C99C))))) {
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp), color = Color.White, shadowElevation = 3.dp) {
            Row(Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(Modifier.size(54.dp).clickable { onBack() }, shape = CircleShape, color = Color(0xFFEAF4FF), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.ArrowBack, "Back", tint = Color(0xFF1877F2), modifier = Modifier.size(27.dp)) } }
                Spacer(Modifier.width(8.dp)); NativeAvatar(peer.name, peer.photoUrl, 48.dp, online = peer.online); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) { Text(chatNickname.ifBlank { peer.name }, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color(0xFF102542), maxLines = 1); Text(if (peer.groupId != null) "Group conversation" else if (peer.online) "Online" else "last seen recently", fontSize = 14.sp, color = Color(0xFF687586), maxLines = 1) }
                if (peer.groupId == null) {
                    Surface(Modifier.size(54.dp).clickable { onCall(false) }, shape = RoundedCornerShape(18.dp), color = Color(0xFFEAF4FF), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Call, "Audio call", tint = Color(0xFF102542), modifier = Modifier.size(25.dp)) } }
                    Spacer(Modifier.width(8.dp))
                    Surface(Modifier.size(54.dp).clickable { onCall(true) }, shape = RoundedCornerShape(18.dp), color = Color(0xFFEAF4FF), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Videocam, "Video call", tint = Color(0xFF102542), modifier = Modifier.size(25.dp)) } }
                }
                Spacer(Modifier.width(6.dp))
                Box { IconButton(onClick = { showChatSettings = true }) { Icon(Icons.Default.MoreVert, "Chat settings", tint = Color(0xFF102542), modifier = Modifier.size(27.dp)) } }
                if (peer.groupId != null) IconButton(onClick = { scope.launch { runCatching { val group = db.collection("groups").document(peer.groupId).get().await(); val ids = (group.get("memberIds") as? List<*>)?.filterIsInstance<String>() ?: emptyList(); val admins = (group.get("adminIds") as? List<*>)?.filterIsInstance<String>() ?: listOfNotNull(group.getString("creatorId")); groupAdmin = userId in admins; groupMemberRows = ids.map { id -> val profile = db.collection("users").document(id).get().await(); id to (profile.getString("name") ?: id) }; showGroupMembers = true }.onFailure { error = it.localizedMessage ?: "Could not load group members" } } }) { Icon(Icons.Default.Group, "Group members") }
            }
        }
        if (error.isNotBlank()) Text(error, color = Color.White, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 12.sp)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp), contentPadding = PaddingValues(top = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(messages.sortedBy { it.time }, key = { it.id }) { msg ->
                val mine = msg.sender == userId
                val clock = if (msg.time > 0) SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(msg.time)) else ""
                if (msg.kind == "call") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Surface(Modifier.widthIn(max = 330.dp).combinedClickable(onClick = {}, onLongClick = { selectedMessage = msg }), shape = RoundedCornerShape(25.dp), color = Color.White, border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB8D6CF)), shadowElevation = 2.dp) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (msg.text.contains("video", true)) Icons.Default.Videocam else Icons.Default.Call, null, tint = Color(0xFF45545B), modifier = Modifier.size(25.dp))
                                Spacer(Modifier.width(10.dp)); Column(Modifier.weight(1f)) { Text(msg.text.ifBlank { "Call" }, fontWeight = FontWeight.Bold, color = Color(0xFF102542), fontSize = 15.sp); Text(clock, color = Color(0xFF687586), fontSize = 12.sp) }
                                Surface(Modifier.clickable { onCall(msg.text.contains("video", true)) }, shape = RoundedCornerShape(22.dp), color = Color(0xFF087DE0)) { Text("Call back", Modifier.padding(horizontal = 14.dp, vertical = 9.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Column(Modifier.widthIn(max = 320.dp).combinedClickable(onClick = {}, onLongClick = { selectedMessage = msg }).background(if (mine) Color(0xFF050709) else Color(0xFFFDFEFE), if (mine) RoundedCornerShape(topStart = 23.dp, topEnd = 23.dp, bottomStart = 23.dp, bottomEnd = 7.dp) else RoundedCornerShape(topStart = 7.dp, topEnd = 23.dp, bottomStart = 23.dp, bottomEnd = 23.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
                            if (msg.replyPreview.isNotBlank()) Text("Reply: " + msg.replyPreview, color = if (mine) Color.LightGray else Color(0xFF687586), fontSize = 11.sp)
                            if (msg.kind == "photo" && msg.photoData.isNotBlank()) { val bitmap = remember(msg.photoData) { runCatching { val payload = msg.photoData.substringAfter(",", msg.photoData); val bytes = Base64.decode(payload, Base64.DEFAULT); BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() }; if (bitmap != null) Image(bitmap, null, Modifier.widthIn(max = 260.dp).heightIn(max = 320.dp)) }
                            if (msg.kind == "voice" && msg.audioData.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = { if (playingMessageId == msg.id) { runCatching { audioPlayer?.pause(); audioPlayer?.release() }; audioPlayer = null; playingMessageId = null } else { runCatching { audioPlayer?.release() }; playingMessageId = msg.id; audioPlayer = runCatching { createNativeAudioPlayer(context, msg.audioData) { playingMessageId = null; audioPlayer = null } }.getOrElse { error = it.localizedMessage ?: "Could not play voice"; playingMessageId = null; null } } }) { Icon(if (playingMessageId == msg.id) Icons.Default.Pause else Icons.Default.PlayArrow, "Play voice", tint = if (mine) Color.White else Color(0xFF1877F2)) }; Text("Voice message • " + msg.duration, color = if (mine) Color.White else Color(0xFF102542)) }
                            if (msg.kind == "video" && msg.videoData.isNotBlank()) { val videoFile = remember(msg.videoData) { runCatching { createNativeMediaFile(context, msg.videoData, "mp4") }.getOrNull() }; if (videoFile != null) AndroidView(factory = { ctx -> VideoView(ctx).apply { val controller = MediaController(ctx); controller.setAnchorView(this); setMediaController(controller); setVideoPath(videoFile.absolutePath) } }, modifier = Modifier.widthIn(max = 250.dp).height(190.dp)) else Text("Video attachment", color = if (mine) Color.White else Color(0xFF102542)) }
                            if (msg.kind == "file" && msg.fileData.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) { Text("📎 " + msg.fileName, color = if (mine) Color.White else Color(0xFF102542), modifier = Modifier.weight(1f)); TextButton(onClick = { saveData = msg.fileData; saveName = msg.fileName.ifBlank { "Shared file" }; saveFileLauncher.launch(saveName) }) { Text("Save") } }
                            if (msg.text.isNotBlank()) Text(msg.text, color = if (mine) Color.White else Color(0xFF102542), fontSize = 16.sp)
                            if (clock.isNotBlank()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { Text(clock, fontSize = 10.sp, color = if (mine) Color(0xFFB8C0C8) else Color(0xFF687586)); if (mine) { Text(if (msg.delivery == "seen" || msg.delivery == "delivered") " ✓✓" else " ✓", fontSize = 12.sp, color = Color(0xFF75DCEB), fontWeight = FontWeight.Bold) } }
                        }
                    }
                }
            }
        }
        if (replyingMessage != null) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Replying to " + if (replyingMessage!!.sender == userId) "your message" else peer.name, fontSize = 11.sp, color = Color.White); Text(replyingMessage!!.text.ifBlank { if (replyingMessage!!.kind == "voice") "Voice message" else "Media" }, maxLines = 1, fontSize = 12.sp, color = Color.White) }; TextButton(onClick = { replyingMessage = null }) { Text("Cancel", color = Color.White) } }
        Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), shape = RoundedCornerShape(36.dp), color = Color.White, shadowElevation = 4.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box { IconButton(enabled = !sending && !isRecording, onClick = { showAttachmentMenu = true }) { Icon(Icons.Default.Add, "Attachments", tint = Color(0xFF1686E8), modifier = Modifier.size(29.dp)) }; DropdownMenu(expanded = showAttachmentMenu, onDismissRequest = { showAttachmentMenu = false }) { DropdownMenuItem(text = { Text("Photo") }, onClick = { showAttachmentMenu = false; photoPicker.launch("image/*") }); DropdownMenuItem(text = { Text("Video") }, onClick = { showAttachmentMenu = false; videoPicker.launch("video/*") }); DropdownMenuItem(text = { Text("File") }, onClick = { showAttachmentMenu = false; filePicker.launch("*/*") }) } }
                IconButton(enabled = !sending, onClick = { photoPicker.launch("image/*") }) { Icon(Icons.Default.Image, "Gallery", tint = Color(0xFF1686E8), modifier = Modifier.size(25.dp)) }
                IconButton(enabled = !sending, onClick = { if (isRecording) { scope.launch { sending = true; try { val recorded = withContext(Dispatchers.IO) { voiceRecorder.stop() }; isRecording = false; val audio = "data:audio/mp4;base64," + Base64.encodeToString(recorded.bytes, Base64.NO_WRAP); val seconds = recorded.durationSeconds; sendMedia("voice", audio, duration = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}") } catch (e: Exception) { error = e.localizedMessage ?: "Voice message failed"; isRecording = false } finally { sending = false } } } else { if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording() else micPermission.launch(Manifest.permission.RECORD_AUDIO) } }) { Icon(if (isRecording) Icons.Default.Stop else Icons.Default.Mic, "Voice message", tint = if (isRecording) Color(0xFFE53935) else Color(0xFF1686E8), modifier = Modifier.size(26.dp)) }
                OutlinedTextField(value = draft, onValueChange = { draft = it; error = "" }, modifier = Modifier.weight(1f), placeholder = { Text(if (isRecording) "Recording…" else "Message…", color = Color(0xFF89939E), fontSize = 16.sp) }, maxLines = 4, shape = RoundedCornerShape(28.dp), colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White, unfocusedBorderColor = Color(0xFFE0E4E8), focusedBorderColor = Color(0xFFB8D5EF)))
                if (draft.isNotBlank()) IconButton(enabled = !sending && !isRecording, onClick = {
                    val text = draft.trim(); if (text.isEmpty()) return@IconButton; sending = true; scope.launch { try { validateNativeChatAccess(db, userId, peer); val now = System.currentTimeMillis(); if (editingMessageId != null) { db.collection("messages").document(editingMessageId!!).update(mapOf("text" to text, "editedAt" to now)).await(); draft = ""; editingMessageId = null; return@launch }; val id = "m_" + now + "_" + (1000..9999).random(); val data = hashMapOf<String, Any?>("id" to id, "roomKey" to room, "senderId" to userId, "senderName" to ownName, "receiverId" to if (peer.groupId == null) peer.id else "", "isGroup" to (peer.groupId != null), "groupId" to peer.groupId, "groupName" to if (peer.groupId != null) peer.name else "", "kind" to "text", "text" to text, "replyPreview" to (replyingMessage?.text?.takeIf { it.isNotBlank() } ?: replyingMessage?.let { if (it.kind == "voice") "Voice message" else "Media" } ?: ""), "deliveryStatus" to "sent", "deliveredAt" to null, "seenAt" to null, "deletedFor" to emptyList<String>(), "deletedForEveryone" to false, "editedAt" to null, "time" to SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(now)), "createdAt" to now); db.collection("messages").document(id).set(data).await(); if (peer.groupId == null) db.collection("users").document(userId).set(mapOf("chatList" to FieldValue.arrayUnion(peer.id)), com.google.firebase.firestore.SetOptions.merge()).await() else db.collection("groups").document(peer.groupId).set(mapOf("lastMessage" to text, "lastMessageAt" to now), com.google.firebase.firestore.SetOptions.merge()).await(); draft = ""; replyingMessage = null; val idToken = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token; if (!idToken.isNullOrBlank()) withContext(Dispatchers.IO) { val payload = JSONObject().put("kind", "message").put("documentId", id).toString().toRequestBody("application/json; charset=utf-8".toMediaType()); val request = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/notify").header("Authorization", "Bearer " + idToken).post(payload).build(); OkHttpClient().newCall(request).execute().close() } } catch (e: Exception) { error = e.localizedMessage ?: "Message could not be sent" } finally { sending = false } }
                }) { if (sending) CircularProgressIndicator(Modifier.size(20.dp)) else Icon(Icons.Default.Send, "Send", tint = Color(0xFF1686E8)) }
                else IconButton(onClick = { draft += "😊" }) { Icon(Icons.Default.EmojiEmotions, "Emoji", tint = Color(0xFF687586), modifier = Modifier.size(25.dp)) }
            }
        }
    }
    if (showChatSettings) {
        var mediaCategory by remember { mutableStateOf("") }
        var brightness by remember { mutableFloatStateOf(chatPrefs.getFloat("wallpaper_brightness_$room", 1f)) }
        var showWallpaper by remember { mutableStateOf(false) }
        var showReport by remember { mutableStateOf(false) }
        var reportReason by remember { mutableStateOf("Spam") }
        androidx.compose.ui.window.Dialog(onDismissRequest = { showChatSettings = false }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color(0xFFEAF4FF))) {
                Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(Modifier.size(48.dp).clickable { showChatSettings = false }, shape = CircleShape, color = Color(0xFFEAF4FF), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.ArrowBack, "Back", tint = Color(0xFF102542)) } }
                    Spacer(Modifier.width(14.dp)); Row(verticalAlignment = Alignment.CenterVertically) { Text("🔹", fontSize = 24.sp); Text("Chat Settings", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542)) }
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = Color.White) {
                        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) { NativeAvatar(peer.name, peer.photoUrl, 82.dp); Column(Modifier.weight(1f).padding(start = 16.dp)) { Text(peer.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542)); Row(verticalAlignment = Alignment.CenterVertically) { Text("@${peer.id}", fontSize = 15.sp, color = Color(0xFF687586), maxLines = 1); TextButton(onClick = { val clip = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager; clip.setPrimaryClip(android.content.ClipData.newPlainText("Username", "@${peer.id}")); error = "Username copied" }) { Text("▢", color = Color(0xFF1877D2), fontSize = 22.sp) } } }; Surface(Modifier.clickable { showChatSettings = false }.padding(2.dp), shape = RoundedCornerShape(30.dp), color = Color(0xFF1687E8)) { Text("Message", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = Color.White, fontWeight = FontWeight.Bold) } }
                    }
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = Color.White) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 17.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("${peer.followersCount}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542)); Text("Followers", color = Color(0xFF687586)) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("${peer.friendsCount}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542)); Text("Friends", color = Color(0xFF687586)) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("${peer.followingCount}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542)); Text("Following", color = Color(0xFF687586)) }
                        }
                    }
                    Surface(Modifier.fillMaxWidth().clickable { showChatSettings = false; error = "Open ${peer.name} profile from Discover" }, shape = RoundedCornerShape(26.dp), color = Color(0xFF087DE8)) { Row(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Person, null, tint = Color.White, modifier = Modifier.size(28.dp)); Text("View Main Profile", Modifier.weight(1f).padding(start = 16.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp); Text("›", color = Color.White, fontSize = 32.sp) } }
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = Color.White) {
                        Column(Modifier.padding(20.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Image, null, tint = Color(0xFF1877D2)); Text("  Media", Modifier.weight(1f), fontSize = 18.sp, color = Color(0xFF102542), fontWeight = FontWeight.SemiBold); Text("›", color = Color(0xFF9AA7B5), fontSize = 28.sp) }
                            Spacer(Modifier.height(16.dp)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Album" to "photo", "Voice" to "voice", "Files" to "file", "Links" to "link").forEach { item -> Surface(Modifier.weight(1f).height(96.dp).clickable { mediaCategory = item.second; scope.launch { runCatching { val snap = db.collection("messages").whereEqualTo("roomKey", room).get().await(); val count = snap.documents.count { d -> val kind = d.getString("kind") ?: "text"; when (item.second) { "photo" -> kind == "photo" || kind == "image"; "voice" -> kind == "voice"; "file" -> kind == "file"; else -> (d.getString("text") ?: "").contains("https://") } }; error = "${item.first}: $count items" }.onFailure { error = it.localizedMessage ?: "Could not load media" } } }, shape = RoundedCornerShape(22.dp), color = Color(0xFFEEF5FF), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) { Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { Text(when(item.second) { "photo" -> "▧"; "voice" -> "♩"; "file" -> "▱"; else -> "↗" }, fontSize = 27.sp, color = Color.Black); Text(item.first, fontSize = 14.sp, color = Color(0xFF102542), fontWeight = FontWeight.Medium) } } } }
                        }
                    }
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = Color.White) {
                        Column(Modifier.padding(horizontal = 18.dp)) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) { Surface(Modifier.size(48.dp), shape = RoundedCornerShape(14.dp), color = Color(0xFFFFE5E5)) { Box(contentAlignment = Alignment.Center) { Text("🔇", fontSize = 23.sp) } }; Text("Mute", Modifier.weight(1f).padding(start = 14.dp), fontSize = 18.sp, color = Color(0xFF102542)); Switch(checked = chatMuted, onCheckedChange = { enabled -> scope.launch { runCatching { val field = if (enabled) FieldValue.arrayUnion(peer.id) else FieldValue.arrayRemove(peer.id); db.collection("users").document(userId).set(mapOf("mutedUsers" to field), com.google.firebase.firestore.SetOptions.merge()).await(); chatMuted = enabled }.onFailure { error = it.localizedMessage ?: "Could not update mute setting" } } }) }
                            HorizontalDivider(color = Color(0xFFB7C9D8), thickness = 2.dp); Text("You: $ownName • Chat partner: ${peer.name}", color = Color(0xFF687586), fontSize = 13.sp)
                            Row(Modifier.fillMaxWidth().padding(vertical = 17.dp), verticalAlignment = Alignment.CenterVertically) { Text("✎", fontSize = 25.sp, color = Color(0xFF1877D2)); Text("Nickname", Modifier.weight(1f).padding(start = 14.dp), fontSize = 17.sp, color = Color(0xFF102542)); OutlinedTextField(nicknameDraft, { nicknameDraft = it.take(32) }, Modifier.weight(1.4f), placeholder = { Text("Set nickname") }, singleLine = true, shape = RoundedCornerShape(16.dp)); Spacer(Modifier.width(8.dp)); Surface(Modifier.clickable { chatPrefs.edit().putString(nicknameKey, nicknameDraft.trim()).apply(); chatNickname = nicknameDraft.trim(); error = "Nickname saved" }, shape = RoundedCornerShape(24.dp), color = Color(0xFF0788E8)) { Text("Save", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = Color.White, fontWeight = FontWeight.Bold) } }
                            HorizontalDivider(color = Color(0xFFB7C9D8), thickness = 2.dp)
                            Row(Modifier.fillMaxWidth().clickable { error = "Create a group with ${peer.name} from the New Group option" }.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Group, null, tint = Color(0xFF1877D2), modifier = Modifier.size(28.dp)); Text("Create group with this user", Modifier.weight(1f).padding(start = 14.dp), color = Color(0xFF102542), fontSize = 17.sp); Text("›", color = Color(0xFF9AA7B5), fontSize = 28.sp) }
                            HorizontalDivider(color = Color(0xFFB7C9D8), thickness = 2.dp)
                            Row(Modifier.fillMaxWidth().clickable { showReport = true }.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) { Text("⚑", color = Color(0xFFE05B66), fontSize = 27.sp); Text("Report User", Modifier.weight(1f).padding(start = 14.dp), color = Color(0xFF102542), fontSize = 17.sp); Text("›", color = Color(0xFF9AA7B5), fontSize = 28.sp) }
                            HorizontalDivider(color = Color(0xFFB7C9D8), thickness = 2.dp)
                            Row(Modifier.fillMaxWidth().clickable { scope.launch { runCatching { val field = if (chatBlocked) FieldValue.arrayRemove(peer.id) else FieldValue.arrayUnion(peer.id); db.collection("users").document(userId).set(mapOf("blockedUsers" to field), com.google.firebase.firestore.SetOptions.merge()).await(); chatBlocked = !chatBlocked }.onFailure { error = it.localizedMessage ?: "Could not update block setting" } } }.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) { Text("⊘", color = Color(0xFFE05B66), fontSize = 27.sp); Text(if (chatBlocked) "Unblock User" else "Block User", Modifier.weight(1f).padding(start = 14.dp), color = Color(0xFF102542), fontSize = 17.sp); Text("›", color = Color(0xFF9AA7B5), fontSize = 28.sp) }
                            HorizontalDivider(color = Color(0xFFB7C9D8), thickness = 2.dp)
                            Row(Modifier.fillMaxWidth().clickable { showWallpaper = true }.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) { Text("◉", color = Color(0xFF1598B8), fontSize = 27.sp); Text("Wallpaper & Brightness", Modifier.weight(1f).padding(start = 14.dp), color = Color(0xFF102542), fontSize = 17.sp); Text("›", color = Color(0xFF9AA7B5), fontSize = 28.sp) }
                        }
                    }
                }
            }
        }
        if (showReport) AlertDialog(onDismissRequest = { showReport = false }, title = { Text("Report ${peer.name}") }, text = { Column { listOf("Spam", "Harassment", "Fake account", "Inappropriate content", "Other").forEach { reason -> Row(Modifier.fillMaxWidth().clickable { reportReason = reason }, verticalAlignment = Alignment.CenterVertically) { RadioButton(reportReason == reason, { reportReason = reason }); Text(reason) } } } }, confirmButton = { TextButton(onClick = { scope.launch { runCatching { db.collection("reports").add(mapOf("reporterId" to userId, "reportedUserId" to peer.id, "reason" to reportReason, "createdAt" to System.currentTimeMillis())).await(); error = "Report submitted" }.onFailure { error = it.localizedMessage ?: "Report failed" }; showReport = false } }) { Text("Submit") } }, dismissButton = { TextButton(onClick = { showReport = false }) { Text("Cancel") } })
        if (showWallpaper) AlertDialog(onDismissRequest = { showWallpaper = false }, title = { Text("Wallpaper & Brightness") }, text = { Column { Text("Brightness ${(brightness * 100).toInt()}%"); Slider(value = brightness, onValueChange = { brightness = it }, valueRange = 0.35f..1f); Text("This setting is saved for this chat.") } }, confirmButton = { TextButton(onClick = { chatPrefs.edit().putFloat("wallpaper_brightness_$room", brightness).apply(); showWallpaper = false; error = "Brightness saved" }) { Text("Save") } }, dismissButton = { TextButton(onClick = { showWallpaper = false }) { Text("Cancel") } })
    }
    if (showForwardDialog) AlertDialog(
        onDismissRequest = { showForwardDialog = false; forwardingMessage = null },
        title = { Text("Forward message") },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                if (forwardLoading) CircularProgressIndicator()
                else if (forwardTargets.isEmpty()) Text("No contacts available.")
                else LazyColumn {
                    items(forwardTargets, key = { it.id }) { target ->
                        Row(Modifier.fillMaxWidth().clickable {
                            val original = forwardingMessage
                            if (original != null) scope.launch {
                                runCatching<Unit> {
                                    val originalDoc = db.collection("messages").document(original.id).get().await()
                                    val source = originalDoc.data ?: error("Original message no longer exists")
                                    val now = System.currentTimeMillis()
                                    val newId = "fw_" + now + "_" + (1000..9999).random()
                                    val copied = HashMap<String, Any?>(source)
                                    copied["id"] = newId
                                    copied["roomKey"] = listOf(userId, target.id).sorted().joinToString("__")
                                    copied["senderId"] = userId
                                    copied["senderName"] = ownName
                                    copied["receiverId"] = target.id
                                    copied["isGroup"] = false
                                    copied["groupId"] = null
                                    copied["groupName"] = ""
                                    copied["deliveryStatus"] = "sent"
                                    copied["deliveredAt"] = null
                                    copied["seenAt"] = null
                                    copied["deletedFor"] = emptyList<String>()
                                    copied["deletedForEveryone"] = false
                                    copied["editedAt"] = null
                                    copied["forwardedFrom"] = original.id
                                    copied["time"] = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(now))
                                    copied["createdAt"] = now
                                    validateNativeChatAccess(db, userId, target)
                                    db.collection("messages").document(newId).set(copied).await()
                                    db.collection("users").document(userId).set(
                                        mapOf("chatList" to FieldValue.arrayUnion(target.id)),
                                        com.google.firebase.firestore.SetOptions.merge()
                                    ).await()
                                    val token = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token
                                    if (!token.isNullOrBlank()) withContext(Dispatchers.IO) {
                                        val body = JSONObject().put("kind", "message").put("documentId", newId).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                                        val request = Request.Builder().url("https://duotalk-notifications.alamin-7ah.workers.dev/notify").header("Authorization", "Bearer " + token).post(body).build()
                                        OkHttpClient().newCall(request).execute().close()
                                    }
                                    error = "Forwarded to @${target.id}"
                                    showForwardDialog = false
                                    forwardingMessage = null
                                    // The message snapshot listeners refresh the chat list automatically.
                                }.onFailure { error = it.localizedMessage ?: "Could not forward message" }
                            }
                        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            NativeAvatar(target.name, target.photoUrl, 38.dp, online = target.online)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(target.name, fontWeight = FontWeight.SemiBold)
                                Text("@${target.id}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showForwardDialog = false; forwardingMessage = null }) { Text("Cancel") } }
    )
    if (showGroupMembers) AlertDialog(
        onDismissRequest = { showGroupMembers = false },
        title = { Text(peer.name + " • Members") },
        text = {
            Column(Modifier.heightIn(max = 360.dp)) {
                if (groupMemberRows.isEmpty()) Text("No members found.")
                else LazyColumn {
                    items(groupMemberRows, key = { it.first }) { member ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(member.second, fontWeight = FontWeight.SemiBold)
                                Text("@" + member.first, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (groupAdmin && member.first != userId) TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        db.collection("groups").document(peer.groupId!!).update(
                                            mapOf("memberIds" to FieldValue.arrayRemove(member.first), "updatedAt" to System.currentTimeMillis())
                                        ).await()
                                        groupMemberRows = groupMemberRows.filterNot { it.first == member.first }
                                    }.onFailure { error = it.localizedMessage ?: "Could not remove member" }
                                }
                            }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showGroupMembers = false }) { Text("Done") } }
    )
    if (selectedMessage != null) {
        val message = selectedMessage!!
        AlertDialog(
            onDismissRequest = { selectedMessage = null },
            title = { Text("Message options") },
            text = { Text(if (message.sender == userId) "Manage your message." else "Remove this message from your chat.") },
            confirmButton = {
                Row {
                    TextButton(onClick = { replyingMessage = message; selectedMessage = null }) { Text("Reply") }
                    TextButton(onClick = {
                        if (message.text.isNotBlank()) {
                            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Duo Talk message", message.text))
                            error = "Message copied"
                        } else error = "This message has no copyable text"
                        selectedMessage = null
                    }) { Text("Copy") }
                    TextButton(onClick = {
                        forwardingMessage = message
                        selectedMessage = null
                        showForwardDialog = true
                        forwardLoading = true
                        scope.launch {
                            runCatching {
                                val snap = db.collection("users").limit(150).get().await()
                                forwardTargets = snap.documents.mapNotNull { doc ->
                                    val id = doc.getString("userId") ?: doc.id
                                    if (id == userId) null else NativeThread(
                                        id, doc.getString("name") ?: id, "", 0L,
                                        photoUrl = doc.getString("photoURL") ?: "",
                                        online = doc.getBoolean("online") == true
                                    )
                                }
                            }.onFailure { error = it.localizedMessage ?: "Could not load forward targets" }
                            forwardLoading = false
                        }
                    }) { Text("Forward") }
                    if (message.sender != userId) TextButton(onClick = {
                        scope.launch {
                            runCatching {
                                db.collection("reports").add(mapOf(
                                    "reporterId" to userId,
                                    "reportedUserId" to message.sender,
                                    "roomKey" to room,
                                    "messageId" to message.id,
                                    "reason" to "Message reported",
                                    "recentMessages" to listOf(mapOf(
                                        "senderId" to message.sender,
                                        "text" to message.text.ifBlank { message.kind }.take(240),
                                        "createdAt" to message.time
                                    )),
                                    "status" to "pending",
                                    "createdAt" to System.currentTimeMillis()
                                )).await()
                                error = "Message reported"
                            }.onFailure { error = it.localizedMessage ?: "Could not report message" }
                        }
                        selectedMessage = null
                    }) { Text("Report", color = MaterialTheme.colorScheme.error) }
                    if (message.sender == userId && message.kind == "text" && System.currentTimeMillis() - message.time <= 15 * 60 * 1000L) TextButton(onClick = {
                        draft = message.text
                        editingMessageId = message.id
                        selectedMessage = null
                    }) { Text("Edit") }
                    TextButton(onClick = {
                        scope.launch {
                            runCatching { db.collection("messages").document(message.id).update("deletedFor", FieldValue.arrayUnion(userId)).await() }
                                .onFailure { error = it.localizedMessage ?: "Could not delete message" }
                        }
                        selectedMessage = null
                    }) { Text("Delete for me") }
                    if (message.sender == userId) TextButton(onClick = {
                        scope.launch {
                            runCatching { db.collection("messages").document(message.id).update("deletedForEveryone", true).await() }
                                .onFailure { error = it.localizedMessage ?: "Could not delete message" }
                        }
                        selectedMessage = null
                    }) { Text("Delete for everyone") }
                }
            },
            dismissButton = { TextButton(onClick = { selectedMessage = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun EmptyNative(title: String, subtitle: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(26.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


@Composable
private fun NativeDiscover(myId: String, onOpen: (NativeThread) -> Unit, onViewProfile: (NativeThread) -> Unit = onOpen) {
    val db = remember { FirebaseFirestore.getInstance() }
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var people by remember { mutableStateOf<List<NativeThread>>(emptyList()) }
    var following by remember { mutableStateOf<Set<String>>(emptySet()) }
    var profileMeta by remember { mutableStateOf<Map<String, Pair<String, String>>>(emptyMap()) }
    var myLocation by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var selectedProfile by remember { mutableStateOf<NativeThread?>(null) }

    LaunchedEffect(myId) {
        runCatching {
            val me = db.collection("users").document(myId).get().await()
            following = (me.get("following") as? List<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
            val blocked = (me.get("blockedUsers") as? List<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
            myLocation = me.getString("location").orEmpty()
            val all = db.collection("users").get().await()
            val followingByUser = all.documents.associate { doc ->
                val id = doc.getString("userId") ?: doc.id
                id to ((doc.get("following") as? List<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet())
            }
            val realCounts = mutableMapOf<String, Int>()
            followingByUser.values.forEach { ids -> ids.forEach { id -> realCounts[id] = (realCounts[id] ?: 0) + 1 } }
            val adminDocs = runCatching { db.collection("adminUserControls").get().await().documents }.getOrElse { emptyList() }
            val adminById = adminDocs.associateBy { it.id }
            val metadata = mutableMapOf<String, Pair<String, String>>()
            people = all.documents.mapNotNull { doc ->
                val id = doc.getString("userId") ?: doc.id
                if (id == myId || id in blocked || (doc.get("blockedUsers") as? List<*>)?.contains(myId) == true) null
                else {
                    val controls = adminById[id]
                    val expiry = (controls?.get("premiumExpiresAt") as? Number)?.toLong() ?: 0L
                    val premiumActive = controls?.getBoolean("premium") == true && (expiry == 0L || expiry > System.currentTimeMillis())
                    val offset = if (premiumActive) ((controls?.get("customFollowerOffset") as? Number)?.toLong() ?: 0L).coerceAtLeast(0L) else 0L
                    val followers = ((realCounts[id] ?: 0).toLong() + offset).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val location = doc.getString("location").orEmpty()
                    val age = (doc.get("age") as? Number)?.toInt()?.toString() ?: doc.getString("age").orEmpty()
                    metadata[id] = age to location
                    NativeThread(
                        id, doc.getString("name") ?: id, doc.getString("bio") ?: "Duo Talk member",
                        doc.getLong("createdAt") ?: 0L, photoUrl = doc.getString("photoURL") ?: "",
                        followersCount = followers, followersCountVisible = doc.getBoolean("followersCountVisible") ?: true,
                        online = doc.getBoolean("online") == true,
                        followingCount = followingByUser[id]?.size ?: 0,
                        friendsCount = (followingByUser[id] ?: emptySet()).count { followedId -> followingByUser[followedId]?.contains(id) == true },
                        followingCountVisible = doc.getBoolean("followingCountVisible") ?: true,
                        verified = adminById[id]?.getBoolean("verified") ?: (id == "alamin_7ah" || id == "priya_moni62")
                    )
                }
            }.sortedByDescending { it.online }
            profileMeta = metadata
        }.onFailure { message = it.localizedMessage ?: "Could not load people" }
        loading = false
    }

    val filteredPeople = people.filter { person ->
        val meta = profileMeta[person.id] ?: ("" to "")
        val matchesQuery = person.name.contains(query, true) || person.id.contains(query, true)
        val matchesFilter = when (filter) {
            "Online Now" -> person.online
            "New" -> person.time > 0L && System.currentTimeMillis() - person.time < 7L * 24 * 60 * 60 * 1000
            "Nearby" -> myLocation.isNotBlank() && meta.second.isNotBlank() && meta.second.equals(myLocation, true)
            else -> true
        }
        matchesQuery && matchesFilter
    }

    Column(
        Modifier.fillMaxSize()
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFFF1F9FF), Color(0xFFE8F5FF), Color(0xFFF0F8FF))))
            .padding(horizontal = 18.dp)
    ) {
        Text("Discover", modifier = Modifier.padding(top = 22.dp), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = DuoTheme.Navy)
        Text("Meet people and start a conversation", modifier = Modifier.padding(top = 2.dp), fontSize = 16.sp, color = DuoTheme.Secondary)
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            placeholder = { Text("Search people...", color = Color(0xFF7B8490), fontSize = 16.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF39A77E), modifier = Modifier.size(25.dp)) },
            singleLine = true, shape = RoundedCornerShape(19.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                focusedBorderColor = Color(0xFFB8C8D5), unfocusedBorderColor = Color(0xFFB8C8D5),
                focusedTextColor = DuoTheme.Navy, unfocusedTextColor = DuoTheme.Navy
            )
        )
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 25.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            listOf("All", "Online Now", "New", "Nearby").forEach { item ->
                val active = filter == item
                Surface(
                    modifier = Modifier.height(43.dp).clickable { filter = item },
                    shape = RoundedCornerShape(25.dp),
                    color = if (active) Color(0xFF20C96B) else Color.White,
                    border = if (active) null else androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB9C8D5))
                ) {
                    Box(Modifier.padding(horizontal = if (item == "Online Now") 17.dp else 19.dp), contentAlignment = Alignment.Center) {
                        Text(item, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (active) Color.White else DuoTheme.Navy, maxLines = 1)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 17.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when (filter) { "Online Now" -> "Online Now - Talk Now"; "New" -> "New People"; "Nearby" -> "People Nearby"; else -> "Online Now - Talk Now" }, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = DuoTheme.Navy)
            Spacer(Modifier.weight(1f))
            Text("${filteredPeople.size} people", fontSize = 12.sp, color = DuoTheme.Secondary)
        }
        if (loading) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = DuoTheme.Primary) }
        } else if (filteredPeople.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                Text(message.ifBlank { "No people found." }, color = DuoTheme.Secondary, modifier = Modifier.padding(top = 24.dp))
            }
        } else {
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(13.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
                contentPadding = PaddingValues(bottom = 18.dp)
            ) {
                items(filteredPeople.size, key = { filteredPeople[it].id }) { index ->
                    val person = filteredPeople[index]
                    val meta = profileMeta[person.id] ?: ("" to "")
                    val isNew = person.time > 0L && System.currentTimeMillis() - person.time < 7L * 24 * 60 * 60 * 1000
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(230.dp).clickable { selectedProfile = person },
                        shape = RoundedCornerShape(24.dp), color = Color.White,
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB9C8D5)), shadowElevation = 1.dp
                    ) {
                        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 13.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().height(91.dp), contentAlignment = Alignment.Center) {
                                NativeAvatar(person.name, person.photoUrl, 88.dp, online = person.online)
                                if (isNew) Surface(
                                    Modifier.align(Alignment.TopStart).padding(start = 27.dp),
                                    shape = RoundedCornerShape(9.dp), color = Color(0xFFE33F46)
                                ) { Text("NEW", Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                Text(person.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = DuoTheme.Navy, maxLines = 1)
                                if (person.verified) {
                                    Spacer(Modifier.width(4.dp))
                                    Surface(shape = CircleShape, color = DuoTheme.Verified, modifier = Modifier.size(16.dp)) {
                                        Box(contentAlignment = Alignment.Center) { Text("✓", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                            Text(listOf(meta.first, meta.second).filter { it.isNotBlank() }.joinToString(", ").ifBlank { "Duo Talk member" }, modifier = Modifier.padding(top = 3.dp), fontSize = 12.sp, color = DuoTheme.Secondary, maxLines = 1)
                            Text(person.preview.ifBlank { "Hello! I'm using Duo Talk ..." }, modifier = Modifier.padding(top = 8.dp), fontSize = 12.sp, color = DuoTheme.Secondary, maxLines = 1)
                            Spacer(Modifier.weight(1f))
                            Text(if (person.followersCountVisible) "${person.followersCount} followers" else "Followers private", fontSize = 14.sp, color = DuoTheme.Navy)
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                val isFollowing = person.id in following
                                Surface(
                                    modifier = Modifier.weight(1f).height(40.dp).clickable {
                                        scope.launch {
                                            runCatching {
                                                val value = if (isFollowing) FieldValue.arrayRemove(person.id) else FieldValue.arrayUnion(person.id)
                                                db.collection("users").document(myId).update("following", value).await()
                                                following = if (isFollowing) following - person.id else following + person.id
                                                people = people.map { item -> if (item.id == person.id) item.copy(followersCount = (item.followersCount + if (isFollowing) -1 else 1).coerceAtLeast(0)) else item }
                                            }.onFailure { message = it.localizedMessage ?: "Follow update failed" }
                                        }
                                    },
                                    shape = RoundedCornerShape(13.dp), color = if (isFollowing) Color(0xFFF0F2F2) else Color(0xFFE7F7EF)
                                ) {
                                    Box(contentAlignment = Alignment.Center) { Text(if (isFollowing) "Following" else "Follow", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (isFollowing) Color(0xFF68746E) else Color(0xFF188A50), maxLines = 1) }
                                }
                                Surface(modifier = Modifier.weight(1f).height(40.dp).clickable { onOpen(person) }, shape = RoundedCornerShape(13.dp), color = Color(0xFF20C96B)) {
                                    Box(contentAlignment = Alignment.Center) { Text("Chat", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (message.isNotBlank() && people.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
    }
    if (selectedProfile != null) {
        val person = selectedProfile!!
        AlertDialog(
            onDismissRequest = { selectedProfile = null },
            title = { Text(person.name + if (person.verified) " ✓" else "", color = if (person.verified) Color(0xFF20A4F3) else MaterialTheme.colorScheme.onSurface) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    NativeAvatar(person.name, person.photoUrl, 76.dp, online = person.online)
                    Text("@"+person.id, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (person.preview.isNotBlank()) Text(person.preview, Modifier.padding(top = 8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(person.friendsCount.toString(), fontWeight = FontWeight.Bold)
                            Text("Friends", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (person.followersCountVisible) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(person.followersCount.toString(), fontWeight = FontWeight.Bold)
                            Text("Followers", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (person.followingCountVisible) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(person.followingCount.toString(), fontWeight = FontWeight.Bold)
                            Text("Following", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(if (person.online) "Online" else "Offline", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = { selectedProfile = null; onOpen(person) }) { Text("Message") } },
            dismissButton = { Row { TextButton(onClick = { selectedProfile = null; onViewProfile(person) }) { Text("View Profile") }; TextButton(onClick = { selectedProfile = null }) { Text("Close") } } }
        )
    }
}

@Composable
private fun NativeCalls(myId: String, onOpen: (NativeThread) -> Unit, onCall: (NativeThread, Boolean) -> Unit) {
    val db = remember { FirebaseFirestore.getInstance() }
    data class CallEntry(
        val peer: NativeThread,
        val incoming: Boolean,
        val video: Boolean,
        val missed: Boolean,
        val duration: String,
        val timestamp: Long
    )
    var calls by remember { mutableStateOf<List<CallEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(myId) {
        loading = true
        runCatching {
            val outgoing = db.collection("callLogs").whereEqualTo("callerId", myId).get().await()
            val incoming = db.collection("callLogs").whereEqualTo("receiverId", myId).get().await()
            val docs = (outgoing.documents + incoming.documents)
                .distinctBy { it.id }
                .sortedByDescending { it.getLong("createdAt") ?: 0L }
            val userCache = mutableMapOf<String, com.google.firebase.firestore.DocumentSnapshot>()
            calls = docs.mapNotNull { doc ->
                val caller = doc.getString("callerId").orEmpty()
                val receiver = doc.getString("receiverId").orEmpty()
                val peerId = if (caller == myId) receiver else caller
                if (peerId.isBlank()) null else {
                    val profile = userCache.getOrPut(peerId) { db.collection("users").document(peerId).get().await() }
                    val rawText = listOf(
                        doc.getString("logText"), doc.getString("status"), doc.getString("result"),
                        doc.getString("callStatus"), doc.getString("type"), doc.getString("mode")
                    ).filterNotNull().joinToString(" ").lowercase()
                    val mode = listOf(doc.getString("mode"), doc.getString("type"), doc.getString("callType"), doc.getString("logText"))
                        .filterNotNull().joinToString(" ").lowercase()
                    val durationRaw = doc.get("duration")
                    val duration = when (durationRaw) {
                        is Number -> {
                            val seconds = durationRaw.toLong().coerceAtLeast(0)
                            "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
                        }
                        is String -> durationRaw.takeIf { it.isNotBlank() && it != "0" }.orEmpty()
                        else -> ""
                    }
                    val timestamp = doc.getLong("createdAt") ?: (doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L)
                    val peer = NativeThread(
                        peerId, profile.getString("name") ?: peerId,
                        doc.getString("logText") ?: doc.getString("mode") ?: "Call",
                        timestamp, photoUrl = profile.getString("photoURL") ?: "",
                        online = profile.getBoolean("online") == true
                    )
                    CallEntry(
                        peer = peer,
                        incoming = caller != myId,
                        video = mode.contains("video"),
                        missed = rawText.contains("missed") || rawText.contains("declined") || rawText.contains("no answer"),
                        duration = duration,
                        timestamp = timestamp
                    )
                }
            }
        }.onFailure { error = it.localizedMessage ?: "Unable to load call history" }
        loading = false
    }

    val bg = androidx.compose.ui.graphics.Brush.verticalGradient(
        listOf(Color(0xFFF0F8FF), Color(0xFFE8F3FF), Color(0xFFDDEEFF))
    )
    Column(Modifier.fillMaxSize().background(bg).padding(horizontal = 18.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp),
            shape = RoundedCornerShape(23.dp),
            color = Color.White
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Call History", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = DuoTheme.Navy)
                Spacer(Modifier.width(18.dp))
                Text("Incoming, outgoing & call duration logs", fontSize = 13.sp, color = DuoTheme.Secondary, maxLines = 1)
            }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = DuoTheme.Primary) }
            calls.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Text(error.ifBlank { "No call history yet." }, modifier = Modifier.padding(top = 28.dp), color = DuoTheme.Secondary)
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 22.dp)
            ) {
                items(calls, key = { it.peer.id + "_" + it.timestamp.toString() + "_" + it.incoming.toString() + "_" + it.video.toString() }) { entry ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onOpen(entry.peer) },
                        shape = RoundedCornerShape(23.dp),
                        color = Color.White,
                        shadowElevation = 1.dp
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            NativeAvatar(entry.peer.name, entry.peer.photoUrl, 68.dp, online = false)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(entry.peer.name, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = DuoTheme.Navy, maxLines = 1)
                                val direction = if (entry.incoming) "↙ Incoming" else "↗ Outgoing"
                                val callKind = if (entry.video) "Video call" else "Audio call"
                                val status = if (entry.missed) "Missed $callKind" else callKind
                                Text(
                                    "$direction • $status" + if (!entry.missed && entry.duration.isNotBlank()) " • ${entry.duration}" else "",
                                    modifier = Modifier.padding(top = 4.dp),
                                    fontSize = 14.sp, color = DuoTheme.Secondary, maxLines = 2
                                )
                                Text(
                                    "• " + if (entry.timestamp > 0L) SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(entry.timestamp)) else "Time unavailable",
                                    fontSize = 13.sp, color = DuoTheme.Secondary
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                modifier = Modifier.size(54.dp).clickable { onCall(entry.peer, false) },
                                shape = CircleShape,
                                color = Color(0xFFEAF4FF),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Call, contentDescription = "Audio call", tint = Color(0xFF53616D), modifier = Modifier.size(25.dp))
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Surface(
                                modifier = Modifier.size(54.dp).clickable { onCall(entry.peer, true) },
                                shape = CircleShape,
                                color = Color(0xFFEAF4FF),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Videocam, contentDescription = "Video call", tint = Color(0xFF53616D), modifier = Modifier.size(26.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativePublicProfile(userId: String, fallbackName: String, onBack: () -> Unit, viewerId: String = userId, editable: Boolean = true, onMessage: () -> Unit = {}) {
    val db = remember { FirebaseFirestore.getInstance() }
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<Map<String, Any>>(emptyMap()) }
    var followers by remember { mutableIntStateOf(0) }; var following by remember { mutableIntStateOf(0) }; var friends by remember { mutableIntStateOf(0) }
    var isFollowing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }; var editField by remember { mutableStateOf<String?>(null) }; var editValue by remember { mutableStateOf("") }; var saving by remember { mutableStateOf(false) }
    LaunchedEffect(userId) { runCatching {
        val doc = db.collection("users").document(userId).get().await(); profile = doc.data ?: emptyMap()
        val viewerDoc = db.collection("users").document(viewerId).get().await()
        val viewerFollowing = (viewerDoc.get("following") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
        isFollowing = userId in viewerFollowing
        val follows = (doc.get("following") as? List<*>)?.filterIsInstance<String>() ?: emptyList(); following = follows.size
        val followerDocs = db.collection("users").whereArrayContains("following", userId).get().await()
        var offset = 0L; runCatching { val c = db.collection("adminUserControls").document(userId).get().await(); val exp = (c.get("premiumExpiresAt") as? Number)?.toLong() ?: 0L; if (c.getBoolean("premium") == true && (exp == 0L || exp > System.currentTimeMillis())) offset = ((c.get("customFollowerOffset") as? Number)?.toLong() ?: 0L).coerceAtLeast(0L) }
        followers = (followerDocs.size().toLong() + offset).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        friends = followerDocs.documents.count { f -> val list = (f.get("following") as? List<*>)?.filterIsInstance<String>() ?: emptyList(); userId in list && (f.getString("userId") ?: f.id) in follows }
    }; loading = false }
    val name = profile["name"] as? String ?: fallbackName; val photo = profile["photoURL"] as? String ?: ""; val cover = (profile["coverPhotoURL"] as? String) ?: (profile["coverURL"] as? String) ?: (profile["bannerURL"] as? String) ?: ""
    val navy = Color(0xFF102542); val muted = Color(0xFF687586); val blue = Color(0xFF1877D2)
    Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFFF1F9FF), Color(0xFFE7F3FF), Color(0xFFDDEEFF))))) {
        Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(48.dp).clickable { onBack() }, shape = CircleShape, color = Color(0xFFEAF4FF), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.ArrowBack, "Back", tint = navy) } }
            Text("Profile", Modifier.padding(start = 16.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = navy)
        }
        if (loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = blue) } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp)) {
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = Color.White, border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) {
                Column {
                    Box(Modifier.fillMaxWidth().height(230.dp).background(Color(0xFFD9EAF8))) { if (cover.startsWith("http")) AsyncImage(cover, "Cover photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Duo Talk", color = Color(0xFF9AB8D2), fontSize = 30.sp, fontWeight = FontWeight.Bold) } }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.offset(y = (-30).dp).size(112.dp).border(4.dp, Color.White, CircleShape).padding(2.dp).clip(CircleShape).background(Color(0xFFEAF4FF)), contentAlignment = Alignment.Center) { if (photo.startsWith("http")) AsyncImage(photo, "Profile picture", Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop) else Text(name.take(1).uppercase(), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = blue) }
                        Column(Modifier.weight(1f).padding(start = 10.dp, top = 10.dp, bottom = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) { Text(name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = navy, maxLines = 1); if (userId == "alamin_7ah" || userId == "priya_moni62" || profile["verified"] == true) { Spacer(Modifier.width(6.dp)); Surface(shape = CircleShape, color = Color(0xFF16A05A), modifier = Modifier.size(19.dp)) { Box(contentAlignment = Alignment.Center) { Text("✓", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp) } } } }
                            Text("@$userId", fontSize = 14.sp, color = muted)
                        }
                    }
                    HorizontalDivider(color = Color(0xFFB7C9D8))
                    Row(Modifier.fillMaxWidth().padding(vertical = 17.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) { Text("$following  ♙ following", color = navy, fontSize = 14.sp); Text("•  $friends  ♧ friends", color = navy, fontSize = 14.sp); Text("•  $followers  ♙ followers", color = navy, fontSize = 14.sp) }
                }
            }
            if (!editable && viewerId != userId) {
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(Modifier.weight(0.85f).height(54.dp).clickable {
                        scope.launch { runCatching {
                            val ref = db.collection("users").document(viewerId)
                            ref.set(mapOf("following" to if (isFollowing) FieldValue.arrayRemove(userId) else FieldValue.arrayUnion(userId)), SetOptions.merge()).await()
                            isFollowing = !isFollowing
                        } }
                    }, shape = RoundedCornerShape(20.dp), color = Color(0xFFEEF5FF), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) {
                        Box(contentAlignment = Alignment.Center) { Text(if (isFollowing) "Following ✓" else "Follow", color = Color(0xFF102542), fontWeight = FontWeight.Bold) }
                    }
                    Surface(Modifier.weight(1.8f).height(58.dp).clickable { onMessage() }, shape = RoundedCornerShape(22.dp), color = Color(0xFF087DE8)) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Email, null, tint = Color.White); Text("Message", Modifier.weight(1f).padding(start = 14.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp); Text("›", color = Color.White, fontSize = 30.sp) }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), color = Color.White, border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB7C9D8))) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) { Text("About", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = navy); Spacer(Modifier.height(12.dp))
                    val fields = listOf(Triple("Bio", "bio", "✎"), Triple("Lives In", "location", "⌖"), Triple("Hometown", "hometown", "⌂"), Triple("School", "school", "♧"), Triple("College / University", "college", "♧"), Triple("Birthday", "dob", "▦"), Triple("Relationship Status", "relationshipStatus", "♡"), Triple("Gender", "gender", "⚥"), Triple("Country", "country", "◎"))
                    fields.forEachIndexed { index, field ->
                        Row(Modifier.fillMaxWidth().then(if (editable) Modifier.clickable { editField = field.second; editValue = profile[field.second]?.toString().orEmpty() } else Modifier).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFEEF5FF)), contentAlignment = Alignment.Center) { Text(field.third, fontSize = 24.sp, color = navy) }
                            Column(Modifier.weight(1f).padding(start = 12.dp)) { Text(field.first, fontSize = 13.sp, color = muted); Text(profile[field.second]?.toString()?.ifBlank { "Add " + field.first.lowercase() } ?: "Add " + field.first.lowercase(), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = navy) }
                            if (editable) Surface(shape = CircleShape, color = Color(0xFFEEF5FF), modifier = Modifier.size(42.dp)) { Box(contentAlignment = Alignment.Center) { Text("✎", fontSize = 21.sp, color = blue) } }
                        }; if (index != fields.lastIndex) HorizontalDivider(color = Color(0xFFB7C9D8))
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
    if (editable && editField != null) AlertDialog(onDismissRequest = { editField = null }, title = { Text("Edit " + editField!!.replaceFirstChar { it.uppercase() }) }, text = { OutlinedTextField(editValue, { editValue = it }, Modifier.fillMaxWidth(), minLines = if (editField == "bio") 2 else 1) }, confirmButton = { TextButton(enabled = !saving, onClick = { saving = true; scope.launch { runCatching { db.collection("users").document(userId).update(editField!!, editValue.trim()).await(); profile = profile + (editField!! to editValue.trim()); editField = null }; saving = false } }) { Text(if (saving) "Saving..." else "Save") } }, dismissButton = { TextButton(onClick = { editField = null }) { Text("Cancel") } })
}
@Composable
private fun NativeProfile(userId: String, fallbackName: String, onLogout: () -> Unit, padding: PaddingValues, onViewProfile: () -> Unit) {
    val db = remember { FirebaseFirestore.getInstance() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("duotalk_native_preferences", 0) }
    var name by remember { mutableStateOf(fallbackName) }
    var bio by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var gender by remember { mutableStateOf("Male") }
    var dob by remember { mutableStateOf("") }
    var photoUrl by remember { mutableStateOf("") }
    var verified by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var followers by remember { mutableIntStateOf(0) }
    var friends by remember { mutableIntStateOf(0) }
    var following by remember { mutableIntStateOf(0) }
    var followersVisible by remember { mutableStateOf(true) }
    var followingVisible by remember { mutableStateOf(true) }
    var friendsPrivate by remember { mutableStateOf(false) }
    var followingPrivate by remember { mutableStateOf(false) }
    var darkMode by remember { mutableStateOf(prefs.getBoolean("darkMode", false)) }
    var callNotifications by remember { mutableStateOf(prefs.getBoolean("callNotifications", true)) }
    var messageNotifications by remember { mutableStateOf(prefs.getBoolean("messageNotifications", true)) }
    var editProfile by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    var notifications by remember { mutableStateOf(false) }
    var appearance by remember { mutableStateOf(false) }
    var infoDialog by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(userId) {
        runCatching {
            val p = db.collection("users").document(userId).get().await()
            name = p.getString("name") ?: fallbackName
            bio = p.getString("bio") ?: ""
            location = p.getString("location") ?: ""
            gender = p.getString("gender") ?: "Male"
            dob = p.getString("dob") ?: ""
            photoUrl = p.getString("photoURL") ?: ""
            followersVisible = p.getBoolean("followersCountVisible") ?: true
            followingVisible = p.getBoolean("followingCountVisible") ?: true
            friendsPrivate = p.getBoolean("friendsListPrivate") ?: false
            followingPrivate = p.getBoolean("followingListPrivate") ?: false
            val follows = (p.get("following") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
            following = follows.size
            val followerDocs = db.collection("users").whereArrayContains("following", userId).get().await()
            val realFollowers = followerDocs.size()
            friends = followerDocs.documents.count { doc ->
                val ids = (doc.get("following") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                userId in ids && (doc.getString("userId") ?: doc.id) in follows
            }
            var offset = 0L
            runCatching {
                val control = db.collection("adminUserControls").document(userId).get().await()
                val expiry = (control.get("premiumExpiresAt") as? Number)?.toLong() ?: 0L
                if (control.getBoolean("premium") == true && (expiry == 0L || expiry > System.currentTimeMillis())) {
                    offset = ((control.get("customFollowerOffset") as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                }
                verified = control.getBoolean("verified") == true
            }
            if (userId == "alamin_7ah" || userId == "priya_moni62") verified = true
            followers = (realFollowers.toLong() + offset).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }.onFailure { status = it.localizedMessage ?: "Could not load account" }
        loading = false
    }

    val pageBg = androidx.compose.ui.graphics.Brush.verticalGradient(
        listOf(Color(0xFFF1F9FF), Color(0xFFE7F3FF), Color(0xFFDDEEFF))
    )
    Column(
        Modifier.fillMaxSize().background(pageBg).padding(padding)
            .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
    ) {
        if (loading) {
            Box(Modifier.fillMaxWidth().height(400.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color(0xFF1877F2)) }
        } else {
            Surface(Modifier.fillMaxWidth().padding(top = 4.dp), shape = RoundedCornerShape(30.dp), color = Color.White) {
                Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(106.dp).border(4.dp, Color(0xFF9ACAF5), CircleShape).padding(3.dp).clip(CircleShape).background(Color(0xFFEAF4FF), CircleShape), contentAlignment = Alignment.Center) {
                            if (photoUrl.startsWith("http")) AsyncImage(model = photoUrl, contentDescription = "Profile photo", modifier = Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
                            else Text(name.take(1).uppercase(), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1877F2))
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542), maxLines = 1)
                                if (verified) {
                                    Spacer(Modifier.width(5.dp))
                                    Surface(shape = CircleShape, color = Color(0xFF16A05A), modifier = Modifier.size(20.dp)) {
                                        Box(contentAlignment = Alignment.Center) { Text("✓", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                                    }
                                }
                            }
                            Text("@$userId", color = Color(0xFF667386), fontSize = 15.sp)
                            Surface(Modifier.padding(top = 10.dp), shape = RoundedCornerShape(20.dp), color = Color(0xFFDDF8E8)) {
                                Text("● Online", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Color(0xFF16834A), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 24.dp, bottom = 18.dp), color = Color(0xFFBFCAD3))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (followersVisible) followers.toString() else "—", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542))
                            Text("♙ Followers", color = Color.Black, fontSize = 14.sp)
                        }
                        Box(Modifier.width(1.dp).height(40.dp).background(Color(0xFFBFCAD3)))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(friends.toString(), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542))
                            Text("♧ Friends", color = Color.Black, fontSize = 14.sp)
                        }
                        Box(Modifier.width(1.dp).height(40.dp).background(Color(0xFFBFCAD3)))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (followingVisible) following.toString() else "—", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542))
                            Text("♙ Following", color = Color.Black, fontSize = 14.sp)
                        }
                    }
                }
            }
            Surface(
                Modifier.fillMaxWidth().padding(top = 18.dp).height(70.dp).clickable { onViewProfile() },
                shape = RoundedCornerShape(23.dp), color = Color(0xFF1177F5)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.Person, null, tint = Color.White, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("View Your Profile", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
            }
            Surface(Modifier.fillMaxWidth().padding(top = 18.dp).clickable { appearance = true }, shape = RoundedCornerShape(25.dp), color = Color.White) {
                Row(Modifier.padding(horizontal = 22.dp, vertical = 19.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (darkMode) "Night Mode" else "Light Mode", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542))
                        Text("Switch between Light & Night", fontSize = 14.sp, color = Color(0xFF687586))
                    }
                    Switch(checked = darkMode, onCheckedChange = {
                        darkMode = it
                        prefs.edit().putBoolean("darkMode", it).apply()
                    })
                }
            }
            Surface(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp), shape = RoundedCornerShape(25.dp), color = Color.White) {
                Column {
                    @Composable fun settingsRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, action: () -> Unit) {
                        Row(Modifier.fillMaxWidth().clickable { action() }.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFEEF5FF)), contentAlignment = Alignment.Center) {
                                Icon(icon, null, tint = Color(0xFF1877D2), modifier = Modifier.size(25.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542))
                                Text(subtitle, fontSize = 13.sp, color = Color(0xFF687586))
                            }
                            Text("›", fontSize = 30.sp, color = Color(0xFF9AA7B4))
                        }
                    }
                    settingsRow(Icons.Default.Person, "Edit Profile", "Update your information") { editProfile = true }
                    HorizontalDivider(color = Color(0xFFBFCAD3))
                    settingsRow(Icons.Default.Security, "Privacy & Security", "Manage your privacy") { privacy = true }
                    HorizontalDivider(color = Color(0xFFBFCAD3))
                    settingsRow(Icons.Default.Notifications, "Notifications", "Customize notification settings") { notifications = true }
                    HorizontalDivider(color = Color(0xFFBFCAD3))
                    settingsRow(Icons.Default.Palette, "Appearance", "Light / Night mode") { appearance = true }
                    HorizontalDivider(color = Color(0xFFBFCAD3))
                    settingsRow(Icons.Default.HelpOutline, "Help & Support", "Get help or contact us") { infoDialog = "help" }
                    HorizontalDivider(color = Color(0xFFBFCAD3))
                    settingsRow(Icons.Default.Info, "About Duo Talk", "Version 1.4.9 • Chat, Voice & Video Call") { infoDialog = "about" }
                }
            }
            if (userId == "alamin_7ah") {
                Surface(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp).clickable { infoDialog = "admin" }, shape = RoundedCornerShape(18.dp), color = Color.Transparent) {
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFEEF5FF)), contentAlignment = Alignment.Center) { Icon(Icons.Default.Security, null, tint = Color(0xFF1877D2)) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text("Admin Panel", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF102542)); Text("Manage Duo Talk users", fontSize = 13.sp, color = Color(0xFF687586)) }
                        Text("›", fontSize = 30.sp, color = Color(0xFF9AA7B4))
                    }
                }
            }
            if (status.isNotBlank()) Text(status, color = Color(0xFFB3261E), modifier = Modifier.padding(bottom = 12.dp))
            OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)) { Text("Sign out") }
        }
    }

    if (editProfile) AlertDialog(
        onDismissRequest = { editProfile = false },
        title = { Text("Edit Profile") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Display name") }, singleLine = true)
            OutlinedTextField(bio, { bio = it }, label = { Text("Bio") }, minLines = 2)
            OutlinedTextField(location, { location = it }, label = { Text("Location") }, singleLine = true)
            OutlinedTextField(gender, { gender = it }, label = { Text("Gender") }, singleLine = true)
            OutlinedTextField(dob, { dob = it }, label = { Text("Date of birth") }, singleLine = true)
        } },
        confirmButton = { TextButton(enabled = !saving && name.trim().length >= 2, onClick = {
            saving = true
            scope.launch {
                runCatching {
                    db.collection("users").document(userId).update(mapOf("name" to name.trim(), "bio" to bio.trim(), "location" to location.trim(), "gender" to gender.trim(), "dob" to dob.trim())).await()
                    status = "Profile updated"
                    editProfile = false
                }.onFailure { status = it.localizedMessage ?: "Could not save profile" }
                saving = false
            }
        }) { Text(if (saving) "Saving..." else "Save") } },
        dismissButton = { TextButton(onClick = { editProfile = false }) { Text("Cancel") } }
    )
    if (privacy) AlertDialog(
        onDismissRequest = { privacy = false }, title = { Text("Privacy & Security") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun privacySwitch(label: String, checked: Boolean, field: String, update: (Boolean) -> Unit) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(checked = checked, onCheckedChange = { value ->
                    update(value); scope.launch { runCatching { db.collection("users").document(userId).set(mapOf(field to value), com.google.firebase.firestore.SetOptions.merge()).await() } }
                }) }
            }
            privacySwitch("Friends list private", friendsPrivate, "friendsListPrivate") { friendsPrivate = it }
            privacySwitch("Following list private", followingPrivate, "followingListPrivate") { followingPrivate = it }
            privacySwitch("Show followers count", followersVisible, "followersCountVisible") { followersVisible = it }
            privacySwitch("Show following count", followingVisible, "followingCountVisible") { followingVisible = it }
        } },
        confirmButton = { TextButton(onClick = { privacy = false }) { Text("Done") } }
    )
    if (notifications) AlertDialog(
        onDismissRequest = { notifications = false }, title = { Text("Notifications") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Call notifications", Modifier.weight(1f)); Switch(checked = callNotifications, onCheckedChange = { callNotifications = it; prefs.edit().putBoolean("callNotifications", it).apply() }) }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Message notifications", Modifier.weight(1f)); Switch(checked = messageNotifications, onCheckedChange = { messageNotifications = it; prefs.edit().putBoolean("messageNotifications", it).apply() }) }
        } },
        confirmButton = { TextButton(onClick = { notifications = false }) { Text("Done") } }
    )
    if (appearance) AlertDialog(
        onDismissRequest = { appearance = false }, title = { Text("Appearance") },
        text = { Row(verticalAlignment = Alignment.CenterVertically) { Text(if (darkMode) "Night Mode" else "Light Mode", Modifier.weight(1f)); Switch(checked = darkMode, onCheckedChange = { darkMode = it; prefs.edit().putBoolean("darkMode", it).apply() }) } },
        confirmButton = { TextButton(onClick = { appearance = false }) { Text("Done") } }
    )
    if (infoDialog.isNotBlank()) AlertDialog(
        onDismissRequest = { infoDialog = "" },
        title = { Text(when(infoDialog) { "about" -> "About Duo Talk"; "help" -> "Help & Support"; "admin" -> "Admin Panel"; else -> "Your Profile" }) },
        text = { Text(when(infoDialog) {
            "about" -> "Duo Talk\nVersion 1.4.9\nChat, Voice & Video Call"
            "help" -> "For help and support, contact the Duo Talk team."
            "admin" -> "Admin tools are available to the owner account."
            else -> "@$userId\n$name\n$bio\n$location"
        }) },
        confirmButton = { TextButton(onClick = { infoDialog = "" }) { Text("Close") } }
    )
}
