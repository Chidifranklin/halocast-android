package com.example.recording

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Samples live microphone RMS amplitude on Dispatchers.IO so the Studio control deck
 * displays real-time responsive audio meter bars before recording starts.
 */
class MicLevelMonitor {
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private var monitorJob: Job? = null

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope) {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) {
                _level.value = 0f
                return@launch
            }
            var recorder: AudioRecord? = null
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuffer * 2
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    return@launch
                }
                recorder.startRecording()
                val buffer = ShortArray(minBuffer / 2)
                var smoothed = 0f
                while (isActive) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        var sumSquares = 0.0
                        for (i in 0 until read) {
                            val s = buffer[i].toDouble()
                            sumSquares += s * s
                        }
                        val rms = sqrt(sumSquares / read)
                        val normalized = if (rms > 1.0) {
                            val db = 20.0 * log10(rms / 32767.0) // -90..0 dB
                            ((db + 55.0) / 50.0).toFloat().coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        smoothed = smoothed * 0.45f + normalized * 0.55f
                        _level.value = smoothed
                    }
                    delay(45L)
                }
            } catch (_: Exception) {
                _level.value = 0f
            } finally {
                try {
                    recorder?.stop()
                } catch (_: Exception) {
                }
                try {
                    recorder?.release()
                } catch (_: Exception) {
                }
                _level.value = 0f
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
        _level.value = 0f
    }
}
