package com.btmicforce

import android.Manifest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.annotation.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.abs

sealed interface TestState {
    data object Idle : TestState
    data class Recording(val progress: Float, val level: Float) : TestState
    data object Playing : TestState
    data class Done(val route: AudioRoute?, val silent: Boolean) : TestState
    data class Failed(@param:StringRes val messageRes: Int) : TestState
}

/**
 * يسجّل 5 ثوانٍ ثم يشغّلها.
 *
 * نستخدم المصدر MIC دون setPreferredDevice عمداً: هكذا يسجّل الاختبار بالطريقة نفسها التي تسجّل بها
 * التطبيقات العادية، فيكشف الميكروفون الذي اختاره النظام فعلاً ولا يعطي نتيجة ناجحة مصطنعة.
 */
object MicTester {
    private const val TAG = "MicTester"
    private const val RATE = 16_000
    private const val SECONDS = 5
    private const val SILENCE_PEAK = 60 // من أصل 32767

    val state = MutableStateFlow<TestState>(TestState.Idle)

    /** جلسة التسجيل الحالية، كي لا تحسبها الخدمة تطبيقاً آخر. */
    @Volatile
    var sessionId = -1
        private set

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun run() = withContext(Dispatchers.IO) {
        state.value = TestState.Recording(0f, 0f)
        try {
            val samples = ShortArray(RATE * SECONDS)
            val route = record(samples)
            state.value = TestState.Playing
            play(samples)
            state.value = TestState.Done(route, silent = samples.maxOf { abs(it.toInt()) } < SILENCE_PEAK)
        } catch (e: CancellationException) {
            state.value = TestState.Idle
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "mic test failed", e)
            state.value = TestState.Failed(R.string.test_failed)
        }
    }

    /** يملأ [out] ويعيد الجهاز الذي التُقط منه الصوت فعلياً. */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private suspend fun record(out: ShortArray): AudioRoute? {
        val minBuffer = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO))
            .setBufferSizeInBytes(maxOf(minBuffer, RATE / 2))
            .build()
        try {
            sessionId = recorder.audioSessionId
            recorder.startRecording()
            var route: AudioRoute? = null
            var offset = 0
            while (offset < out.size) {
                currentCoroutineContext().ensureActive()
                val read = recorder.read(out, offset, minOf(RATE / 20, out.size - offset))
                check(read > 0) { "AudioRecord.read returned $read" }
                val peak = (offset until offset + read).maxOf { abs(out[it].toInt()) }
                offset += read
                recorder.routedDevice?.let { route = it.toRoute() }
                state.value = TestState.Recording(offset.toFloat() / out.size, peak / 32768f)
            }
            return route
        } finally {
            recorder.release()
            sessionId = -1
        }
    }

    private suspend fun play(samples: ShortArray) {
        // أثناء الإجبار تكون قناة SCO مفتوحة، فنشغّل عبرها؛ وإلا فعبر مسار الوسائط المعتاد
        val usage =
            if (AppState.enabled.value) AudioAttributes.USAGE_VOICE_COMMUNICATION
            else AudioAttributes.USAGE_MEDIA
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(format(AudioFormat.CHANNEL_OUT_MONO))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        try {
            track.write(samples, 0, samples.size)
            track.play()
            delay(SECONDS * 1000L + 300)
        } finally {
            track.release()
        }
    }

    private fun format(channelMask: Int) = AudioFormat.Builder()
        .setSampleRate(RATE)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setChannelMask(channelMask)
        .build()
}
