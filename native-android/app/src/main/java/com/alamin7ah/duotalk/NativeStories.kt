package com.alamin7ah.duotalk

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import coil.compose.AsyncImage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import java.io.ByteArrayOutputStream

private data class NativeStory(val id: String, val name: String, val image: String, val caption: String, val mine: Boolean, val archived: Boolean = false)

@Composable
internal fun NativeStories(userId: String) {
    val db = remember { FirebaseFirestore.getInstance() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stories by remember { mutableStateOf<List<NativeStory>>(emptyList()) }
    var selected by remember { mutableStateOf<NativeStory?>(null) }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var archivedStories by remember { mutableStateOf<List<NativeStory>>(emptyList()) }
    var showArchive by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val me = db.collection("users").document(userId).get().await()
        val mine = db.collection("users").document(userId).collection("myStories").document("active").get().await()
        val result = mutableListOf<NativeStory>()
        if (mine.exists()) {
            val image = mine.getString("image").orEmpty()
            val created = mine.getLong("createdAt") ?: 0L
            if (image.isNotBlank() && System.currentTimeMillis() - created >= 86400000L) {
                val storyId = mine.getString("storyId") ?: "story_" + created
                db.collection("users").document(userId).collection("storyArchive").document(storyId)
                    .set((mine.data ?: emptyMap()) + mapOf("storyId" to storyId, "archivedAt" to (created + 86400000L), "archiveReason" to "expired"), com.google.firebase.firestore.SetOptions.merge()).await()
                db.collection("users").document(userId).collection("myStories").document("active").delete().await()
            } else if (image.isNotBlank()) {
                result.add(NativeStory(userId, "Your story", image, mine.getString("caption").orEmpty(), true))
            }
        }
        val ids = linkedSetOf<String>()
        (me.get("chatList") as? List<*>)?.filterIsInstance<String>()?.let { ids.addAll(it) }
        for (id in ids.filter { it != userId }.take(60)) {
            runCatching {
                val story = db.collection("users").document(id).collection("myStories").document("active").get().await()
                if (story.exists()) {
                    val image = story.getString("image").orEmpty()
                    val created = story.getLong("createdAt") ?: 0L
                    if (image.isNotBlank() && System.currentTimeMillis() - created < 86400000L) {
                        val profile = db.collection("users").document(id).get().await()
                        result.add(NativeStory(id, profile.getString("name") ?: id, image, story.getString("caption").orEmpty(), false))
                    }
                }
            }
        }
        stories = result
        archivedStories = runCatching {
            db.collection("users").document(userId).collection("storyArchive")
                .orderBy("archivedAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
                .limit(40).get().await().documents.mapNotNull { doc ->
                    val image = doc.getString("image").orEmpty()
                    if (image.isBlank()) null else NativeStory(doc.id, "Archived story", image, doc.getString("caption").orEmpty(), true, true)
                }
        }.getOrElse { emptyList() }
        loading = false
    }

    LaunchedEffect(userId) { runCatching { refresh() }.onFailure { loading = false; status = it.localizedMessage ?: "Stories unavailable" } }
    LaunchedEffect(selected?.id) {
        if (selected != null) {
            delay(5000)
            selected = null
        }
    }
    var pendingImage by remember { mutableStateOf("") }
    var pendingCaption by remember { mutableStateOf("") }
    var showComposer by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = "Preparing story…"
            runCatching {
                val stream = context.contentResolver.openInputStream(uri) ?: error("Could not read selected image")
                val bitmap = stream.use { BitmapFactory.decodeStream(it) } ?: error("Could not decode selected image")
                val scale = minOf(1f, 1280f / maxOf(bitmap.width, bitmap.height))
                val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
                val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
                val resized = Bitmap.createScaledBitmap(bitmap, width, height, true)
                var quality = 78
                var bytes: ByteArray
                do {
                    val output = ByteArrayOutputStream()
                    resized.compress(Bitmap.CompressFormat.JPEG, quality, output)
                    bytes = output.toByteArray()
                    quality -= 8
                } while (bytes.size > 560000 && quality >= 38)
                pendingImage = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
                pendingCaption = ""
                showComposer = true
                status = ""
                bitmap.recycle()
                if (resized !== bitmap) resized.recycle()
            }.onFailure { status = it.localizedMessage ?: "Story image could not be prepared" }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = DuoTheme.Primary)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                item(key = "add-story") {
                    Column(Modifier.width(64.dp).clickable { picker.launch("image/*") }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(64.dp).background(DuoTheme.BackgroundTop, CircleShape).padding(3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(Modifier.fillMaxSize().clip(CircleShape).background(DuoTheme.Card), contentAlignment = Alignment.Center) {
                                Text("+", color = DuoTheme.Primary, fontSize = 30.sp, fontWeight = FontWeight.Light)
                            }
                        }
                        Text("Add Story", fontSize = 11.sp, color = DuoTheme.Navy, maxLines = 1)
                    }
                }
                items(stories, key = { it.id }) { story ->
                    Column(Modifier.width(64.dp).clickable { selected = story }, horizontalAlignment = Alignment.CenterHorizontally) {
                        val bitmap = remember(story.image) {
                            runCatching {
                                val payload = story.image.substringAfter(",", story.image)
                                val bytes = Base64.decode(payload, Base64.DEFAULT)
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                            }.getOrNull()
                        }
                        Box(Modifier.size(64.dp).background(DuoTheme.Primary.copy(alpha = .16f), CircleShape).padding(3.dp), contentAlignment = Alignment.Center) {
                            if (story.image.startsWith("https://")) AsyncImage(model = story.image, contentDescription = "${story.name} story", modifier = Modifier.fillMaxSize().clip(CircleShape))
                            else if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize().clip(CircleShape))
                            else Text(story.name.take(1).uppercase(), color = DuoTheme.Primary, fontWeight = FontWeight.Bold)
                        }
                        Text(if (story.mine) "Your story" else story.name, fontSize = 11.sp, color = DuoTheme.Navy, maxLines = 1)
                    }
                }
            }
        }
        if (status.isNotBlank()) Text(status, fontSize = 11.sp, color = DuoTheme.Secondary)
    }

    if (showArchive) AlertDialog(
        onDismissRequest = { showArchive = false },
        title = { Text("Story archive") },
        text = {
            if (archivedStories.isEmpty()) Text("No archived stories yet.")
            else LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(archivedStories, key = { it.id }) { story ->
                    Column(Modifier.width(150.dp).clickable {
                        showArchive = false
                        selected = story
                    }) {
                        val bytes = remember(story.image) {
                            runCatching { Base64.decode(story.image.substringAfter(","), Base64.DEFAULT) }.getOrNull()
                        }
                        val bitmap = remember(bytes) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
                        if (story.image.startsWith("https://")) AsyncImage(model = story.image, contentDescription = "Archived story", modifier = Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(10.dp)))
                        else if (bitmap != null) Image(bitmap, null, Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(10.dp)))
                        Text(story.caption.ifBlank { "Archived story" }, maxLines = 2, fontSize = 12.sp)
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    db.collection("users").document(userId).collection("storyArchive").document(story.id).delete().await()
                                    archivedStories = archivedStories.filterNot { it.id == story.id }
                                }.onFailure { status = it.localizedMessage ?: "Could not delete archived story" }
                            }
                        }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showArchive = false }) { Text("Close") } }
    )

    if (showComposer) AlertDialog(
        onDismissRequest = { showComposer = false; pendingImage = ""; pendingCaption = "" },
        title = { Text("New story") },
        text = {
            Column {
                val preview = remember(pendingImage) {
                    runCatching {
                        val bytes = Base64.decode(pendingImage.substringAfter(","), Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }.getOrNull()
                }
                if (preview != null) Image(preview, null, Modifier.fillMaxWidth().heightIn(max = 250.dp).clip(RoundedCornerShape(12.dp)))
                OutlinedTextField(pendingCaption, { pendingCaption = it }, Modifier.fillMaxWidth(), label = { Text("Caption (optional)") }, maxLines = 3)
            }
        },
        confirmButton = {
            TextButton(enabled = pendingImage.isNotBlank(), onClick = {
                scope.launch {
                    runCatching {
                        val now = System.currentTimeMillis()
                        val profile = db.collection("users").document(userId).get().await()
                        db.collection("users").document(userId).collection("myStories").document("active").set(
                            mapOf("storyId" to "story_" + now, "image" to pendingImage, "caption" to pendingCaption.trim(), "name" to (profile.getString("name") ?: userId), "createdAt" to now, "timeLabel" to "Just now")
                        ).await()
                        showComposer = false; pendingImage = ""; pendingCaption = ""
                        refresh()
                        status = "Story added"
                    }.onFailure { status = it.localizedMessage ?: "Story upload failed" }
                }
            }) { Text("Publish") }
        },
        dismissButton = { TextButton(onClick = { showComposer = false }) { Text("Cancel") } }
    )

    if (selected != null) {
        val story = selected!!
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(story.name) },
            text = {
                val bytes = remember(story.image) {
                    runCatching {
                        val payload = story.image.substringAfter(",", story.image)
                        Base64.decode(payload, Base64.DEFAULT)
                    }.getOrNull()
                }
                val bitmap = remember(bytes) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (story.image.startsWith("https://")) AsyncImage(model = story.image, contentDescription = "${story.name} story", modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(14.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                    else if (bitmap != null) Image(bitmap, null, Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(14.dp)))
                    if (story.caption.isNotBlank()) Text(story.caption, Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                Row {
                    if (story.archived) {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    db.collection("users").document(userId).collection("storyArchive").document(story.id).delete().await()
                                    archivedStories = archivedStories.filterNot { it.id == story.id }
                                }.onFailure { status = it.localizedMessage ?: "Could not delete archived story" }
                                selected = null
                            }
                        }) { Text("Delete from archive", color = MaterialTheme.colorScheme.error) }
                    } else if (story.mine) {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    val active = db.collection("users").document(userId).collection("myStories").document("active").get().await()
                                    val data = active.data ?: emptyMap()
                                    val storyId = active.getString("storyId") ?: "story_" + (active.getLong("createdAt") ?: System.currentTimeMillis())
                                    db.collection("users").document(userId).collection("storyArchive").document(storyId)
                                        .set(data + mapOf("storyId" to storyId, "archivedAt" to System.currentTimeMillis(), "archiveReason" to "manual"), com.google.firebase.firestore.SetOptions.merge()).await()
                                    db.collection("users").document(userId).collection("myStories").document("active").delete().await()
                                    refresh()
                                }.onFailure { status = it.localizedMessage ?: "Could not archive story" }
                                selected = null
                            }
                        }) { Text("Archive") }
                        TextButton(onClick = {
                            scope.launch {
                                runCatching { db.collection("users").document(userId).collection("myStories").document("active").delete().await(); refresh() }
                                    .onFailure { status = it.localizedMessage ?: "Could not delete story" }
                                selected = null
                            }
                        }) { Text("Delete") }
                    }
                    TextButton(onClick = { selected = null }) { Text("Close") }
                }
            }
        )
    }
}
