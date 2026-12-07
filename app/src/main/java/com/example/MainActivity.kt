package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.authStateFlow
import com.example.auth.signOutUser
import com.example.data.AudioCaptureMode
import com.example.data.HaloCastRepository
import com.example.data.UiState
import com.example.data.WebcamBackground
import com.example.recording.RecordingStateHolder
import com.example.recording.ScreenRecordService
import com.example.ui.AuthScreen
import com.example.ui.LibraryScreen
import com.example.ui.RecordingDetailScreen
import com.example.ui.SettingsScreen
import com.example.ui.SharedRecordingViewerScreen
import com.example.ui.StudioScreen
import com.example.ui.theme.HaloCastTheme
import com.example.viewmodel.AppTab
import com.example.viewmodel.HaloCastViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HaloCastTheme {
                AppContent()
            }
        }
    }
}

@Composable
private fun AppContent() {
    val auth = remember { Firebase.auth }
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedStudioShell(
                currentUserId = user.uid,
                userDisplayName = user.displayName ?: user.email?.substringBefore("@") ?: "Creator",
                userEmail = user.email,
                userPhotoUrl = user.photoUrl?.toString()
            )
        }
    }
}

@Composable
private fun AuthenticatedStudioShell(
    currentUserId: String,
    userDisplayName: String,
    userEmail: String?,
    userPhotoUrl: String?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: HaloCastViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                HaloCastViewModel(HaloCastRepository(db), currentUserId)
            }
        }
    )

    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val studioConfig by viewModel.studioConfig.collectAsStateWithLifecycle()
    val recordingState by viewModel.recordingState.collectAsStateWithLifecycle()
    val recordingsState by viewModel.recordingsState.collectAsStateWithLifecycle()
    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedRecordingId by viewModel.selectedRecordingId.collectAsStateWithLifecycle()
    val activeSharedViewer by viewModel.activeSharedViewer.collectAsStateWithLifecycle()
    val transferProgress by viewModel.transferProgress.collectAsStateWithLifecycle()
    val downloadedFiles by viewModel.downloadedFiles.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val localPrefs = remember(context) {
        context.getSharedPreferences("halocast_local_prefs", Context.MODE_PRIVATE)
    }

    // Restore user's previously chosen webcam background on launch
    LaunchedEffect(Unit) {
        val savedBg = WebcamBackground.fromRaw(localPrefs.getString("webcam_background", null))
        if (savedBg != WebcamBackground.DEFAULT) {
            viewModel.updateStudioConfig(persistDefaults = false) { it.copy(webcamBackground = savedBg) }
        }
    }

    // Track permission state refreshes on resume (e.g., returning from Overlay Settings)
    var permissionTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasCameraPermission = remember(permissionTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }
    val hasMicPermission = remember(permissionTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val hasNotificationPermission = remember(permissionTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val hasOverlayPermission = remember(permissionTick) {
        Settings.canDrawOverlays(context)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionTick++
        if (!granted) {
            viewModel.notifyMessage("Camera permission denied. Facecam preview requires camera access.")
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionTick++
        if (!granted) {
            viewModel.notifyMessage("Microphone permission denied. Recording will capture video only.")
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        permissionTick++
    }

    val overlaySettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        permissionTick++
    }

    var showOverlayPromptDialog by remember { mutableStateOf(false) }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val prepareIntent = ScreenRecordService.createPrepareIntent(
                context = context,
                resultCode = result.resultCode,
                resultData = result.data!!,
                config = studioConfig
            )
            ContextCompat.startForegroundService(context, prepareIntent)
            // Minimize HaloCast so the user can navigate to any screen/app before starting capture
            (context as? Activity)?.moveTaskToBack(true)
        } else {
            viewModel.notifyMessage("Screen capture permission was cancelled.")
        }
    }

    val launchScreenCapture = {
        val projectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    val requestOverlaySettings = {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        overlaySettingsLauncher.launch(intent)
    }

    // Collect completed recordings emitted by ScreenRecordService
    LaunchedEffect(Unit) {
        RecordingStateHolder.completedCaptures.collect { capture ->
            viewModel.handleCompletedCapture(context, capture)
        }
    }

    // Display Snackbar feedback
    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val recordingsList = (recordingsState as? UiState.Success)?.data.orEmpty()
    val selectedRecording = remember(recordingsList, selectedRecordingId) {
        recordingsList.firstOrNull { it.id == selectedRecordingId }
    }
    val inDetailScreen = selectedRecording != null || activeSharedViewer != null

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useNavigationRail && !inDetailScreen) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        NavigationBarItem(
                            selected = selectedTab == AppTab.STUDIO,
                            onClick = { viewModel.selectTab(AppTab.STUDIO) },
                            icon = {
                                Icon(
                                    imageVector = if (selectedTab == AppTab.STUDIO) {
                                        Icons.Filled.RadioButtonChecked
                                    } else {
                                        Icons.Outlined.RadioButtonUnchecked
                                    },
                                    contentDescription = stringResource(R.string.nav_studio)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_studio)) },
                            modifier = Modifier.testTag("nav_studio_tab")
                        )
                        NavigationBarItem(
                            selected = selectedTab == AppTab.LIBRARY,
                            onClick = { viewModel.selectTab(AppTab.LIBRARY) },
                            icon = {
                                Icon(
                                    imageVector = if (selectedTab == AppTab.LIBRARY) {
                                        Icons.Filled.VideoLibrary
                                    } else {
                                        Icons.Outlined.VideoLibrary
                                    },
                                    contentDescription = stringResource(R.string.nav_library)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_library)) },
                            modifier = Modifier.testTag("nav_library_tab")
                        )
                        NavigationBarItem(
                            selected = selectedTab == AppTab.SETTINGS,
                            onClick = { viewModel.selectTab(AppTab.SETTINGS) },
                            icon = {
                                Icon(
                                    imageVector = if (selectedTab == AppTab.SETTINGS) {
                                        Icons.Filled.Settings
                                    } else {
                                        Icons.Outlined.Settings
                                    },
                                    contentDescription = stringResource(R.string.nav_settings)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_settings)) },
                            modifier = Modifier.testTag("nav_settings_tab")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail && !inDetailScreen) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        NavigationRailItem(
                            selected = selectedTab == AppTab.STUDIO,
                            onClick = { viewModel.selectTab(AppTab.STUDIO) },
                            icon = {
                                Icon(
                                    imageVector = if (selectedTab == AppTab.STUDIO) {
                                        Icons.Filled.RadioButtonChecked
                                    } else {
                                        Icons.Outlined.RadioButtonUnchecked
                                    },
                                    contentDescription = stringResource(R.string.nav_studio)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_studio)) },
                            modifier = Modifier.testTag("rail_studio_tab")
                        )
                        NavigationRailItem(
                            selected = selectedTab == AppTab.LIBRARY,
                            onClick = { viewModel.selectTab(AppTab.LIBRARY) },
                            icon = {
                                Icon(
                                    imageVector = if (selectedTab == AppTab.LIBRARY) {
                                        Icons.Filled.VideoLibrary
                                    } else {
                                        Icons.Outlined.VideoLibrary
                                    },
                                    contentDescription = stringResource(R.string.nav_library)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_library)) },
                            modifier = Modifier.testTag("rail_library_tab")
                        )
                        NavigationRailItem(
                            selected = selectedTab == AppTab.SETTINGS,
                            onClick = { viewModel.selectTab(AppTab.SETTINGS) },
                            icon = {
                                Icon(
                                    imageVector = if (selectedTab == AppTab.SETTINGS) {
                                        Icons.Filled.Settings
                                    } else {
                                        Icons.Outlined.Settings
                                    },
                                    contentDescription = stringResource(R.string.nav_settings)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_settings)) },
                            modifier = Modifier.testTag("rail_settings_tab")
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when {
                        activeSharedViewer != null -> {
                            val shared = activeSharedViewer!!
                            SharedRecordingViewerScreen(
                                shared = shared,
                                cachedFile = downloadedFiles[shared.id],
                                transferProgress = transferProgress?.takeIf { it.recordingId == shared.id },
                                onBack = { viewModel.closeDetail() },
                                onLoadFromCloud = { viewModel.loadSharedVideoForPlayback(context, shared) }
                            )
                        }

                        selectedRecording != null -> {
                            RecordingDetailScreen(
                                recording = selectedRecording,
                                cachedCloudFile = downloadedFiles[selectedRecording.id],
                                transferProgress = transferProgress?.takeIf { it.recordingId == selectedRecording.id },
                                onBack = { viewModel.closeDetail() },
                                onSaveDetails = { newTitle, newNotes ->
                                    viewModel.saveRecordingDetails(selectedRecording, newTitle, newNotes)
                                },
                                onUploadToCloud = {
                                    viewModel.uploadRecordingToCloud(context, selectedRecording)
                                },
                                onLoadFromCloud = {
                                    viewModel.loadCloudVideoForPlayback(context, selectedRecording)
                                },
                                onToggleShareLink = { enable ->
                                    viewModel.toggleShareLink(selectedRecording, enable)
                                },
                                onDelete = {
                                    viewModel.deleteRecording(context, selectedRecording)
                                },
                                onNotify = { viewModel.notifyMessage(it) }
                            )
                        }

                        selectedTab == AppTab.STUDIO -> {
                            StudioScreen(
                                config = studioConfig,
                                recordingState = recordingState,
                                hasCameraPermission = hasCameraPermission,
                                hasMicPermission = hasMicPermission,
                                hasOverlayPermission = hasOverlayPermission,
                                onUpdateConfig = { transform ->
                                    viewModel.updateStudioConfig(persistDefaults = false) { prev ->
                                        val next = transform(prev)
                                        if (next.webcamBackground != prev.webcamBackground) {
                                            localPrefs.edit()
                                                .putString("webcam_background", next.webcamBackground.name)
                                                .apply()
                                        }
                                        next
                                    }
                                },
                                onRequestCameraPermission = {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                },
                                onRequestMicPermission = {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onRequestOverlayPermission = {
                                    requestOverlaySettings()
                                },
                                onStartRecordingClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    if (studioConfig.audioMode != AudioCaptureMode.MUTED && !hasMicPermission) {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    } else if (studioConfig.facecamEnabled && !hasCameraPermission) {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    } else if (!hasOverlayPermission) {
                                        showOverlayPromptDialog = true
                                    } else {
                                        launchScreenCapture()
                                    }
                                },
                                onMinimizeToChooseScreen = {
                                    (context as? Activity)?.moveTaskToBack(true)
                                },
                                onBeginCaptureNow = {
                                    ScreenRecordService.sendAction(context, ScreenRecordService.ACTION_BEGIN_CAPTURE)
                                },
                                onCancelStandby = {
                                    ScreenRecordService.sendAction(context, ScreenRecordService.ACTION_CANCEL_STANDBY)
                                },
                                onCancelCountdown = {
                                    ScreenRecordService.sendAction(context, ScreenRecordService.ACTION_CANCEL_STANDBY)
                                },
                                onPauseResumeClick = {
                                    ScreenRecordService.sendAction(context, ScreenRecordService.ACTION_PAUSE_RESUME)
                                },
                                onToggleMicMuteDuringRecording = {
                                    ScreenRecordService.sendAction(context, ScreenRecordService.ACTION_TOGGLE_MIC)
                                },
                                onStopRecordingClick = {
                                    ScreenRecordService.sendAction(context, ScreenRecordService.ACTION_STOP)
                                }
                            )
                        }

                        selectedTab == AppTab.LIBRARY -> {
                            LibraryScreen(
                                recordingsState = recordingsState,
                                selectedFilter = libraryFilter,
                                searchQuery = searchQuery,
                                transferProgress = transferProgress,
                                onSelectFilter = { viewModel.setLibraryFilter(it) },
                                onSearchQueryChange = { viewModel.setSearchQuery(it) },
                                onOpenRecording = { viewModel.openRecordingDetail(it) },
                                onUploadToCloud = { item -> viewModel.uploadRecordingToCloud(context, item) },
                                onOpenSharedCode = { code -> viewModel.openSharedRecordingByCode(code) },
                                onGoToStudio = { viewModel.selectTab(AppTab.STUDIO) }
                            )
                        }

                        selectedTab == AppTab.SETTINGS -> {
                            SettingsScreen(
                                displayName = userDisplayName,
                                email = userEmail,
                                photoUrl = userPhotoUrl,
                                recordings = recordingsList,
                                config = studioConfig,
                                hasCameraPermission = hasCameraPermission,
                                hasMicPermission = hasMicPermission,
                                hasNotificationPermission = hasNotificationPermission,
                                hasOverlayPermission = hasOverlayPermission,
                                onRequestCameraPermission = {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                },
                                onRequestMicPermission = {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                },
                                onRequestNotificationPermission = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                onRequestOverlayPermission = {
                                    requestOverlaySettings()
                                },
                                onUpdateDefaults = { transform ->
                                    viewModel.updateStudioConfig(persistDefaults = true, transform = transform)
                                },
                                onSignOutClick = {
                                    signOutUser(credentialManager, scope)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showOverlayPromptDialog) {
        AlertDialog(
            onDismissRequest = { showOverlayPromptDialog = false },
            title = { Text("Enable Floating Bubble?") },
            text = {
                Text(
                    "Allow HaloCast to display over other apps so your circular facecam bubble and Start Recording toolbar appear on whichever screen you choose. Controls automatically hide before capture starts so only your facecam bubble is saved."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOverlayPromptDialog = false
                        requestOverlaySettings()
                    },
                    modifier = Modifier.testTag("dialog_enable_overlay_button")
                ) {
                    Text("Enable Overlay")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showOverlayPromptDialog = false
                        launchScreenCapture()
                    },
                    modifier = Modifier.testTag("dialog_continue_notification_button")
                ) {
                    Text("Use Notification")
                }
            }
        )
    }
}
