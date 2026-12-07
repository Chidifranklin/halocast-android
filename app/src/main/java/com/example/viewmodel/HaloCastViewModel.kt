package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AudioCaptureMode
import com.example.data.CaptureResolution
import com.example.data.FacecamRingStyle
import com.example.data.FacecamSize
import com.example.data.HaloCastRepository
import com.example.data.LibraryFilter
import com.example.data.RecordingConfig
import com.example.data.RecordingItem
import com.example.data.SharedRecordingItem
import com.example.data.StorageDestination
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.recording.CompletedCapture
import com.example.recording.RecordingRuntimeState
import com.example.recording.RecordingStateHolder
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class AppTab {
    STUDIO,
    LIBRARY,
    SETTINGS
}

data class TransferProgress(
    val recordingId: String,
    val label: String,
    val progress: Float
)

class HaloCastViewModel(
    private val repository: HaloCastRepository,
    private val currentUserId: String
) : ViewModel() {

    private companion object {
        const val TAG = "HaloCastVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }

    private val _selectedTab = MutableStateFlow(AppTab.STUDIO)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _studioConfig = MutableStateFlow(RecordingConfig())
    val studioConfig: StateFlow<RecordingConfig> = _studioConfig.asStateFlow()

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedRecordingId = MutableStateFlow<String?>(null)
    val selectedRecordingId: StateFlow<String?> = _selectedRecordingId.asStateFlow()

    private val _activeSharedViewer = MutableStateFlow<SharedRecordingItem?>(null)
    val activeSharedViewer: StateFlow<SharedRecordingItem?> = _activeSharedViewer.asStateFlow()

    private val _transferProgress = MutableStateFlow<TransferProgress?>(null)
    val transferProgress: StateFlow<TransferProgress?> = _transferProgress.asStateFlow()

    private val _downloadedFiles = MutableStateFlow<Map<String, File>>(emptyMap())
    val downloadedFiles: StateFlow<Map<String, File>> = _downloadedFiles.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    val recordingState: StateFlow<RecordingRuntimeState> = RecordingStateHolder.state

    private var defaultsLoaded = false

    val userProfileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { profile ->
            if (profile != null && !defaultsLoaded) {
                defaultsLoaded = true
                _studioConfig.update { current ->
                    current.copy(
                        resolution = CaptureResolution.fromRaw(profile.defaultResolution),
                        fps = if (profile.defaultFps == 60) 60 else 30,
                        bitrateMbps = if (profile.defaultBitrateMbps in listOf(8, 12, 20)) profile.defaultBitrateMbps else 12,
                        audioMode = AudioCaptureMode.fromRaw(profile.defaultAudioMode),
                        facecamEnabled = profile.defaultFacecamEnabled,
                        facecamSize = FacecamSize.fromRaw(profile.defaultFacecamSize),
                        countdownSec = if (profile.defaultCountdownSec in listOf(0, 3, 5)) profile.defaultCountdownSec else 3,
                        destination = StorageDestination.fromRaw(profile.defaultDestination)
                    )
                }
            }
            UiState.Success(profile)
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing user profile", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load profile"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val recordingsState: StateFlow<UiState<List<RecordingItem>>> = repository.observeRecordings(currentUserId)
        .map<List<RecordingItem>, UiState<List<RecordingItem>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing recordings", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load recordings"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    init {
        Firebase.auth.currentUser?.let { user ->
            viewModelScope.launch {
                repository.ensureUserProfile(user)
            }
        }
        viewModelScope.launch {
            RecordingStateHolder.errors.collect { msg ->
                _snackbarMessages.tryEmit(msg)
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun openRecordingDetail(recordingId: String) {
        _activeSharedViewer.value = null
        _selectedRecordingId.value = recordingId
    }

    fun closeDetail() {
        _selectedRecordingId.value = null
        _activeSharedViewer.value = null
    }

    fun updateStudioConfig(persistDefaults: Boolean = false, transform: (RecordingConfig) -> RecordingConfig) {
        val updated = transform(_studioConfig.value)
        _studioConfig.value = updated
        if (persistDefaults) {
            viewModelScope.launch {
                val res = repository.updatePreferences(currentUserId, updated)
                if (res.isFailure) {
                    _snackbarMessages.tryEmit("Could not sync defaults to cloud.")
                }
            }
        }
    }

    fun handleCompletedCapture(context: Context, capture: CompletedCapture) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val createResult = repository.createRecording(
                userId = currentUserId,
                title = capture.title,
                durationMs = capture.durationMs,
                fileSizeBytes = capture.fileSizeBytes,
                width = capture.width,
                height = capture.height,
                fps = capture.fps,
                audioMode = capture.audioMode,
                facecamEnabled = capture.facecamEnabled,
                storageMode = capture.destination,
                localUri = capture.localUri,
                thumbnailBase64 = capture.thumbnailBase64
            )
            createResult.onFailure { err ->
                _snackbarMessages.tryEmit("Saved locally, but cloud index failed: ${err.localizedMessage}")
                return@launch
            }
            val newId = createResult.getOrNull() ?: return@launch
            _selectedTab.value = AppTab.LIBRARY
            _selectedRecordingId.value = newId

            if (capture.destination == StorageDestination.CLOUD) {
                val tempItem = RecordingItem(
                    id = newId,
                    userId = currentUserId,
                    title = capture.title,
                    durationMs = capture.durationMs,
                    fileSizeBytes = capture.fileSizeBytes,
                    width = capture.width,
                    height = capture.height,
                    fps = capture.fps,
                    audioMode = capture.audioMode.name,
                    facecamEnabled = capture.facecamEnabled,
                    storageMode = StorageDestination.CLOUD.name,
                    cloudSynced = true,
                    localUri = capture.localUri,
                    thumbnailBase64 = capture.thumbnailBase64
                )
                uploadRecordingToCloud(appContext, tempItem, autoShare = true)
            } else {
                _snackbarMessages.tryEmit("Saved to Movies/HaloCast on your device.")
            }
        }
    }

    fun uploadRecordingToCloud(
        context: Context,
        recording: RecordingItem,
        autoShare: Boolean = false
    ) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            _transferProgress.value = TransferProgress(recording.id, "Uploading to Cloud…", 0.05f)
            val result = repository.uploadRecordingToCloud(appContext, currentUserId, recording) { progress ->
                _transferProgress.value = TransferProgress(recording.id, "Uploading to Cloud…", progress)
            }
            _transferProgress.value = null
            result.onSuccess { storedVideoChunks ->
                if (autoShare) {
                    val ownerName = (userProfileState.value as? UiState.Success)?.data?.displayName
                        ?: Firebase.auth.currentUser?.displayName
                        ?: "Creator"
                    val updated = recording.copy(
                        cloudSynced = true,
                        cloudVideoStored = storedVideoChunks,
                        storageMode = StorageDestination.CLOUD.name
                    )
                    repository.toggleShareLink(currentUserId, ownerName, updated, enable = true)
                }
                val message = if (storedVideoChunks) {
                    "Uploaded to Cloud & ready to share!"
                } else {
                    "Cloud metadata synced (file >12 MB stays on device; use Share File)."
                }
                _snackbarMessages.tryEmit(message)
            }.onFailure { err ->
                _snackbarMessages.tryEmit("Cloud upload failed: ${err.localizedMessage ?: "Try again"}")
            }
        }
    }

    fun loadCloudVideoForPlayback(context: Context, recording: RecordingItem) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            _transferProgress.value = TransferProgress(recording.id, "Loading from Cloud…", 0.1f)
            val result = repository.downloadUserCloudVideoToCache(
                context = appContext,
                userId = currentUserId,
                recordingId = recording.id,
                chunkCount = recording.chunkCount
            ) { progress ->
                _transferProgress.value = TransferProgress(recording.id, "Loading from Cloud…", progress)
            }
            _transferProgress.value = null
            result.onSuccess { file ->
                _downloadedFiles.update { it + (recording.id to file) }
                _snackbarMessages.tryEmit("Loaded from Cloud.")
            }.onFailure { err ->
                _snackbarMessages.tryEmit("Cloud load failed: ${err.localizedMessage ?: "Unavailable"}")
            }
        }
    }

    fun loadSharedVideoForPlayback(context: Context, shared: SharedRecordingItem) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            _transferProgress.value = TransferProgress(shared.id, "Streaming shared cast…", 0.1f)
            val result = repository.downloadSharedVideoToCache(
                context = appContext,
                shareId = shared.id,
                chunkCount = shared.chunkCount
            ) { progress ->
                _transferProgress.value = TransferProgress(shared.id, "Streaming shared cast…", progress)
            }
            _transferProgress.value = null
            result.onSuccess { file ->
                _downloadedFiles.update { it + (shared.id to file) }
            }.onFailure { err ->
                _snackbarMessages.tryEmit("Could not load shared video: ${err.localizedMessage}")
            }
        }
    }

    fun saveRecordingDetails(recording: RecordingItem, title: String, notes: String) {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) {
            _snackbarMessages.tryEmit("Title cannot be empty.")
            return
        }
        viewModelScope.launch {
            val res = repository.updateRecordingDetails(currentUserId, recording, trimmedTitle, notes)
            res.onSuccess {
                _snackbarMessages.tryEmit("Recording details saved.")
            }.onFailure { err ->
                _snackbarMessages.tryEmit("Update failed: ${err.localizedMessage}")
            }
        }
    }

    fun toggleShareLink(recording: RecordingItem, enable: Boolean) {
        val ownerName = (userProfileState.value as? UiState.Success)?.data?.displayName
            ?: Firebase.auth.currentUser?.displayName
            ?: "Creator"
        viewModelScope.launch {
            if (enable && recording.cloudVideoStored && recording.chunkCount > 0) {
                _transferProgress.value = TransferProgress(recording.id, "Publishing share link…", 0.15f)
            }
            val res = repository.toggleShareLink(
                userId = currentUserId,
                ownerName = ownerName,
                recording = recording,
                enable = enable
            ) { progress ->
                _transferProgress.value = TransferProgress(recording.id, "Publishing share link…", progress)
            }
            _transferProgress.value = null
            res.onSuccess { shareId ->
                if (enable && shareId != null) {
                    _snackbarMessages.tryEmit("Shareable link active: halocast.app/share/$shareId")
                } else {
                    _snackbarMessages.tryEmit("Shareable link turned off.")
                }
            }.onFailure { err ->
                _snackbarMessages.tryEmit("Sharing error: ${err.localizedMessage}")
            }
        }
    }

    fun openSharedRecordingByCode(rawCode: String) {
        viewModelScope.launch {
            val res = repository.fetchSharedRecording(rawCode)
            res.onSuccess { shared ->
                _selectedRecordingId.value = null
                _activeSharedViewer.value = shared
            }.onFailure { err ->
                _snackbarMessages.tryEmit(err.localizedMessage ?: "Shared recording not found.")
            }
        }
    }

    fun deleteRecording(context: Context, recording: RecordingItem) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val res = repository.deleteRecording(appContext, currentUserId, recording)
            res.onSuccess {
                if (_selectedRecordingId.value == recording.id) {
                    _selectedRecordingId.value = null
                }
                _snackbarMessages.tryEmit("Recording deleted.")
            }.onFailure { err ->
                _snackbarMessages.tryEmit("Delete failed: ${err.localizedMessage}")
            }
        }
    }

    fun notifyMessage(message: String) {
        _snackbarMessages.tryEmit(message)
    }
}
