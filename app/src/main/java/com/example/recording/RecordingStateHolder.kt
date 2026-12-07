package com.example.recording

import com.example.data.AudioCaptureMode
import com.example.data.RecordingConfig
import com.example.data.StorageDestination
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface RecordingRuntimeState {
    data object Idle : RecordingRuntimeState
    data class Standby(val config: RecordingConfig) : RecordingRuntimeState
    data class Countdown(val secondsRemaining: Int) : RecordingRuntimeState
    data class Recording(
        val elapsedMs: Long,
        val paused: Boolean,
        val micMuted: Boolean,
        val facecamVisible: Boolean,
        val config: RecordingConfig
    ) : RecordingRuntimeState
    data object Finalizing : RecordingRuntimeState
}

data class CompletedCapture(
    val title: String,
    val localUri: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val fps: Int,
    val audioMode: AudioCaptureMode,
    val facecamEnabled: Boolean,
    val destination: StorageDestination,
    val thumbnailBase64: String?
)

object RecordingStateHolder {
    private val _state = MutableStateFlow<RecordingRuntimeState>(RecordingRuntimeState.Idle)
    val state: StateFlow<RecordingRuntimeState> = _state.asStateFlow()

    private val _completedCaptures = MutableSharedFlow<CompletedCapture>(extraBufferCapacity = 4)
    val completedCaptures: SharedFlow<CompletedCapture> = _completedCaptures.asSharedFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    fun updateState(newState: RecordingRuntimeState) {
        _state.value = newState
    }

    fun emitCompletedCapture(capture: CompletedCapture) {
        _completedCaptures.tryEmit(capture)
    }

    fun emitError(message: String) {
        _errors.tryEmit(message)
    }
}
