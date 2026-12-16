package com.alamin7ah.duotalk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
