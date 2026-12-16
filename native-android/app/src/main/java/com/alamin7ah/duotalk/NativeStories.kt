package com.alamin7ah.duotalk

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import kotlinx.coroutines.tasks.await
import java.io.ByteArrayOutputStream

private data class NativeStory(val id: String, val name: String, val image: String, val caption: String, val mine: Boolean)

@Composable
internal fun NativeStories(userId: String) {
    val db = remember { FirebaseFirestore.getInstance() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stories by remember { mutableStateOf<List<NativeStory>>(emptyList()) }
    var selected by remember { mutableStateOf<NativeStory?>(null) }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }

    suspend fun refresh() {
        val me = db.collection("users").document(userId).get().await()
        val mine = db.collection("users").document(userId).collection("myStories").document("active").get().await()
        val result = mutableListOf<NativeStory>()
        if (mine.exists()) {
            val image = mine.getString("image").orEmpty()
            val created = mine.getLong("createdAt") ?: 0L
            if (image.isNotBlank() && System.currentTimeMillis() - created < 86400000L) {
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
        loading = false
    }

    LaunchedEffect(userId) { runCatching { refresh() }.onFailure { loading = false; status = it.localizedMessage ?: "Stories unavailable" } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = "Uploading story…"
            runCatching {
                val bitmap = context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                    ?: error("Could not read selected image")
                var width = bitmap.width
                var height = bitmap.height
                val scale = minOf(1f, 1280f / maxOf(width, height))
                width = (width * scale).toInt().coerceAtLeast(1)
                height = (height * scale).toInt().coerceAtLeast(1)
                val resized = Bitmap.createScaledBitmap(bitmap, width, height, true)
                var quality = 78
                var bytes: ByteArray
                do {
                    val output = ByteArrayOutputStream()
                    resized.compress(Bitmap.CompressFormat.JPEG, quality, output)
                    bytes = output.toByteArray()
                    quality -= 8
                } while (bytes.size > 560000 && quality >= 38)
                val dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
                val now = System.currentTimeMillis()
                db.collection("users").document(userId).collection("myStories").document("active").set(
                    mapOf("storyId" to "story_" + now, "image" to dataUrl, "caption" to "", "name" to (db.collection("users").document(userId).get().await().getString("name") ?: userId), "createdAt" to now, "timeLabel" to "Just now")
                ).await()
                refresh()
                status = "Story added"
                bitmap.recycle()
                if (resized !== bitmap) resized.recycle()
            }.onFailure { status = it.localizedMessage ?: "Story upload failed" }
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Stories", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { picker.launch("image/*") }) { Text("+ Add story") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(stories, key = { it.id }) { story ->
                Column(Modifier.width(70.dp).clickable { selected = story }, horizontalAlignment = Alignment.CenterHorizontally) {
                    val bitmap = remember(story.image) {
                        runCatching {
                            val payload = story.image.substringAfter(",", story.image)
                            BitmapFactory.decodeByteArray(Base64.decode(payload, Base64.DEFAULT), 0, Base64.decode(payload, Base64.DEFAULT).size)?.asImageBitmap()
                        }.getOrNull()
                    }
                    Box(Modifier.size(62.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = .15f), CircleShape).padding(3.dp), contentAlignment = Alignment.Center) {
                        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize().clip(CircleShape))
                        else Text(story.name.take(1).uppercase(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    Text(if (story.mine) "Your story" else story.name, fontSize = 11.sp, maxLines = 1)
                }
            }
        }
        if (status.isNotBlank()) Text(status, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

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
                    if (bitmap != null) Image(bitmap, null, Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(14.dp)))
                    if (story.caption.isNotBlank()) Text(story.caption, Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } }
        )
    }
}
