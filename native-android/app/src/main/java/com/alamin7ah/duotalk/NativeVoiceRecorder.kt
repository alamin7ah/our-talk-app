package com.alamin7ah.duotalk

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

internal data class NativeRecordedVoice(val bytes: ByteArray, val durationSeconds: Long)

internal class NativeVoiceRecorder(context: Context) {
    private val appContext = context.applicationContext
    private var recorder: MediaRecorder? = null
    private var output: File? = null
    private var startedAt = 0L

    fun start() {
        check(recorder == null) { "Voice recording is already active" }
        val file = File(appContext.cacheDir, "duotalk_voice_${System.currentTimeMillis()}.m4a")
        val media = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(appContext) else MediaRecorder()
        try {
            media.setAudioSource(MediaRecorder.AudioSource.MIC)
            media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            media.setAudioEncodingBitRate(32000)
            media.setOutputFile(file.absolutePath)
            media.prepare()
            media.start()
            recorder = media
            output = file
            startedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            runCatching { media.release() }
            file.delete()
            throw e
        }
    }

    fun stop(): NativeRecordedVoice {
        val media = recorder ?: error("No active voice recording")
        val file = output ?: error("Recording file is missing")
        recorder = null
        output = null
        try {
            media.stop()
        } catch (e: Exception) {
            file.delete()
            throw IllegalStateException("Voice recording was too short. Hold the microphone a little longer.", e)
        } finally {
            runCatching { media.release() }
        }
        val bytes = file.readBytes()
        file.delete()
        require(bytes.isNotEmpty() && bytes.size <= 600000) { "Voice recording is too large. Record a shorter message." }
        val duration = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(1L)
        return NativeRecordedVoice(bytes, duration)
    }

    fun cancel() {
        val media = recorder
        recorder = null
        runCatching { media?.stop() }
        runCatching { media?.release() }
        output?.delete()
        output = null
    }
}
