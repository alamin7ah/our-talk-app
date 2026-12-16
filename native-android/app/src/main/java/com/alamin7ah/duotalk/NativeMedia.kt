package com.alamin7ah.duotalk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream

internal fun compressNativePhoto(context: Context, uri: Uri): String {
    val original = context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
        ?: error("Could not read selected photo")
    val scale = minOf(1f, 1280f / maxOf(original.width, original.height))
    val resized = Bitmap.createScaledBitmap(original, (original.width * scale).toInt().coerceAtLeast(1), (original.height * scale).toInt().coerceAtLeast(1), true)
    var quality = 78
    var bytes: ByteArray
    do {
        val out = ByteArrayOutputStream()
        resized.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bytes = out.toByteArray()
        quality -= 8
    } while (bytes.size > 560000 && quality >= 38)
    if (resized !== original) resized.recycle()
    original.recycle()
    require(bytes.size <= 700000) { "Photo is too large. Choose a smaller image." }
    return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
}


internal fun readNativeDataUrl(context: android.content.Context, uri: android.net.Uri, maxBytes: Int): String {
    val output = java.io.ByteArrayOutputStream()
    context.contentResolver.openInputStream(uri).use { input ->
        requireNotNull(input) { "Could not open selected file" }
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "File is too large. Choose a smaller file." }
            output.write(buffer, 0, count)
        }
    }
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    return "data:" + mime + ";base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
}

internal fun nativeDisplayName(context: android.content.Context, uri: android.net.Uri): String {
    var name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "Shared file"
    runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index) ?: name
            }
        }
    }
    return name.ifBlank { "Shared file" }
}

internal fun createNativeMediaFile(context: android.content.Context, dataUrl: String, extension: String): java.io.File {
    val bytes = Base64.decode(dataUrl.substringAfter(","), Base64.DEFAULT)
    val file = java.io.File(context.cacheDir, "duotalk_${System.currentTimeMillis()}.${extension}")
    file.writeBytes(bytes)
    return file
}

internal fun createNativeAudioPlayer(context: android.content.Context, dataUrl: String, onFinished: () -> Unit): MediaPlayer {
    val file = createNativeMediaFile(context, dataUrl, "m4a")
    return MediaPlayer().apply {
        setDataSource(file.absolutePath)
        setOnPreparedListener { start() }
        setOnCompletionListener { runCatching { release() }; file.delete(); onFinished() }
        setOnErrorListener { _, _, _ -> runCatching { release() }; file.delete(); onFinished(); true }
        prepareAsync()
    }
}
