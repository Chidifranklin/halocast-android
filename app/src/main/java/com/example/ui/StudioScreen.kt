package com.example.ui

import android.util.Size
import android.widget.ImageView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AudioCaptureMode
import com.example.data.CaptureResolution
import com.example.data.FacecamRingStyle
import com.example.data.FacecamSize
import com.example.data.RecordingConfig
import com.example.data.StorageDestination
import com.example.data.WebcamBackground
import com.example.data.formatDuration
import com.example.recording.FacecamBackgroundEngine
import com.example.recording.MicLevelMonitor
import com.example.recording.RecordingRuntimeState
import com.example.ui.theme.ElectricCobalt
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MintLive
import com.example.ui.theme.SignalVermilion
import java.util.concurrent.Executors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudioScreen(
    config: RecordingConfig,
    recordingState: RecordingRuntimeState,
    hasCameraPermission: Boolean,
    hasMicPermission: Boolean,
    hasOverlayPermission: Boolean,
    onUpdateConfig: ((RecordingConfig) -> RecordingConfig) -> Unit,
    onRequestCameraPermission: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onStartRecordingClick: () -> Unit,
    onMinimizeToChooseScreen: () -> Unit,
    onBeginCaptureNow: () -> Unit,
    onCancelStandby: () -> Unit,
    onCancelCountdown: () -> Unit,
    onPauseResumeClick: () -> Unit,
    onToggleMicMuteDuringRecording: () -> Unit,
    onStopRecordingClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val micMonitor = remember { MicLevelMonitor() }
    val micLevel by micMonitor.level.collectAsStateWithLifecycle()

    val isRecording = recordingState is RecordingRuntimeState.Recording
    val isIdle = recordingState is RecordingRuntimeState.Idle

    // Run live mic RMS visualizer ONLY when idle and mic is active
    LaunchedEffect(hasMicPermission, config.audioMode, isIdle) {
        if (hasMicPermission && config.audioMode != AudioCaptureMode.MUTED && isIdle) {
            micMonitor.start(scope)
        } else {
            micMonitor.stop()
        }
    }
    DisposableEffect(Unit) {
        onDispose { micMonitor.stop() }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Studio Status Header
            StudioHeaderBar(
                recordingState = recordingState,
                hasOverlayPermission = hasOverlayPermission,
                onRequestOverlayPermission = onRequestOverlayPermission
            )

            // Interactive Facecam + Screen Stage Preview Card
            FacecamStageCard(
                config = config,
                recordingState = recordingState,
                hasCameraPermission = hasCameraPermission,
                micLevel = micLevel,
                onRequestCameraPermission = onRequestCameraPermission,
                onToggleFacecam = { onUpdateConfig { it.copy(facecamEnabled = !it.facecamEnabled) } },
                onFlipCamera = { onUpdateConfig { it.copy(useFrontCamera = !it.useFrontCamera) } },
                onSelectSize = { size -> onUpdateConfig { it.copy(facecamSize = size) } },
                onSelectRing = { ring -> onUpdateConfig { it.copy(facecamRingStyle = ring) } },
                onSelectBackground = { bg -> onUpdateConfig { it.copy(webcamBackground = bg) } }
            )

            // Primary Capture Controls (Idle vs Standby vs Countdown vs Active Recording)
            PrimaryCaptureDeck(
                recordingState = recordingState,
                config = config,
                onStartRecordingClick = onStartRecordingClick,
                onMinimizeToChooseScreen = onMinimizeToChooseScreen,
                onBeginCaptureNow = onBeginCaptureNow,
                onCancelStandby = onCancelStandby,
                onCancelCountdown = onCancelCountdown,
                onPauseResumeClick = onPauseResumeClick,
                onToggleMicMuteDuringRecording = onToggleMicMuteDuringRecording,
                onStopRecordingClick = onStopRecordingClick
            )

            // Audio Controls Mixer Card (Loom-style)
            AudioMixerCard(
                audioMode = config.audioMode,
                hasMicPermission = hasMicPermission,
                micLevel = micLevel,
                enabled = isIdle,
                onSelectAudioMode = { mode ->
                    if (mode != AudioCaptureMode.MUTED && !hasMicPermission) {
                        onRequestMicPermission()
                    }
                    onUpdateConfig { it.copy(audioMode = mode) }
                },
                onRequestMicPermission = onRequestMicPermission
            )

            // Save Destination Selector (Local Device vs Cloud Sync)
            DestinationSelectorCard(
                destination = config.destination,
                enabled = isIdle,
                onSelectDestination = { dest -> onUpdateConfig { it.copy(destination = dest) } }
            )

            // Capture Quality Specs Card
            CaptureSpecsCard(
                config = config,
                enabled = isIdle,
                onSelectResolution = { res -> onUpdateConfig { it.copy(resolution = res) } },
                onSelectFps = { fps -> onUpdateConfig { it.copy(fps = fps) } },
                onSelectCountdown = { sec -> onUpdateConfig { it.copy(countdownSec = sec) } }
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun StudioHeaderBar(
    recordingState: RecordingRuntimeState,
    hasOverlayPermission: Boolean,
    onRequestOverlayPermission: () -> Unit
) {
    val pulseTransition = rememberInfiniteTransition(label = "rec_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "rec_alpha"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val (dotColor, statusText) = when (recordingState) {
                    is RecordingRuntimeState.Recording -> {
                        if (recordingState.paused) {
                            Color(0xFFFFB020) to stringResource(R.string.studio_paused)
                        } else {
                            SignalVermilion to stringResource(R.string.studio_recording)
                        }
                    }
                    is RecordingRuntimeState.Standby -> ElectricCobalt to "Armed — choose any screen & tap REC"
                    is RecordingRuntimeState.Countdown -> SignalVermilion to "Starting in ${recordingState.secondsRemaining}s…"
                    is RecordingRuntimeState.Finalizing -> ElectricCobalt to "Saving video…"
                    is RecordingRuntimeState.Idle -> MintLive to stringResource(R.string.studio_ready)
                }
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .alpha(if (recordingState is RecordingRuntimeState.Recording && !recordingState.paused) pulseAlpha else 1f)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Overlay Floating Bubble Status Pill
        Surface(
            onClick = onRequestOverlayPermission,
            shape = RoundedCornerShape(50),
            color = if (hasOverlayPermission) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
            border = BorderStroke(
                1.dp,
                if (hasOverlayPermission) MintLive.copy(alpha = 0.45f) else ElectricCobalt.copy(alpha = 0.45f)
            ),
            modifier = Modifier.testTag("overlay_permission_chip")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Layers,
                    contentDescription = null,
                    tint = if (hasOverlayPermission) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (hasOverlayPermission) "Overlay Ready" else "Enable Bubble",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hasOverlayPermission) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
                )
            }
        }
    }
}

@Composable
private fun FacecamStageCard(
    config: RecordingConfig,
    recordingState: RecordingRuntimeState,
    hasCameraPermission: Boolean,
    micLevel: Float,
    onRequestCameraPermission: () -> Unit,
    onToggleFacecam: () -> Unit,
    onFlipCamera: () -> Unit,
    onSelectSize: (FacecamSize) -> Unit,
    onSelectRing: (FacecamRingStyle) -> Unit,
    onSelectBackground: (WebcamBackground) -> Unit
) {
    val isIdle = recordingState is RecordingRuntimeState.Idle
    val ringColor = Color(config.facecamRingStyle.colorArgb)
    val bubbleDiameter = when (config.facecamSize) {
        FacecamSize.SMALL -> 104.dp
        FacecamSize.MEDIUM -> 132.dp
        FacecamSize.LARGE -> 158.dp
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (config.facecamEnabled) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                        contentDescription = null,
                        tint = if (config.facecamEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.studio_facecam_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (config.facecamEnabled && hasCameraPermission && isIdle) {
                        FilledTonalIconButton(
                            onClick = onFlipCamera,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("flip_camera_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Cameraswitch,
                                contentDescription = stringResource(R.string.studio_flip_camera),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            if (!config.facecamEnabled && !hasCameraPermission) {
                                onRequestCameraPermission()
                            }
                            onToggleFacecam()
                        },
                        enabled = isIdle,
                        shape = RoundedCornerShape(50),
                        color = if (config.facecamEnabled) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        modifier = Modifier.testTag("toggle_facecam_button")
                    ) {
                        Text(
                            text = if (config.facecamEnabled) "ON" else "OFF",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (config.facecamEnabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Stylized Screen Frame with Circular Facecam Bubble
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF141928),
                                Color(0xFF1B2338),
                                Color(0xFF121622)
                            )
                        )
                    )
                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp))
                    .padding(14.dp)
            ) {
                // Spec Badge top-left
                Surface(
                    color = Color(0xAA0E1016),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Text(
                        text = "${config.resolution.label} • ${config.fps}fps • ${config.bitrateMbps}Mbps",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFDCE4FF),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                // Circular Facecam Preview or Prompt
                Box(
                    modifier = Modifier.align(Alignment.Center),
                    contentAlignment = Alignment.Center
                ) {
                    if (config.facecamEnabled && hasCameraPermission && isIdle) {
                        Box(
                            modifier = Modifier
                                .size(bubbleDiameter)
                                .clip(CircleShape)
                                .border(3.5.dp, ringColor, CircleShape)
                                .padding(3.5.dp)
                                .clip(CircleShape)
                        ) {
                            LiveFacecamBubblePreview(
                                useFrontCamera = config.useFrontCamera,
                                webcamBackground = config.webcamBackground,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else if (config.facecamEnabled && !hasCameraPermission) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, ringColor.copy(alpha = 0.6f), CircleShape)
                                    .background(Color(0x33FFFFFF)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Videocam,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            OutlinedButton(
                                onClick = onRequestCameraPermission,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, ringColor),
                                modifier = Modifier.testTag("grant_camera_stage_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.studio_grant_camera),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    } else if (!isIdle && config.facecamEnabled) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(84.dp)
                                    .clip(CircleShape)
                                    .border(3.dp, ringColor, CircleShape)
                                    .background(Color(0x28FF4D3D)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Videocam,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Floating facecam active in overlay",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFDCE4FF)
                            )
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Filled.VideocamOff,
                                contentDescription = null,
                                tint = Color(0x88FFFFFF),
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Screen-only capture",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xAAFFFFFF)
                            )
                        }
                    }
                }

                // Active Virtual Background Badge at bottom-left of stage
                if (config.facecamEnabled) {
                    Surface(
                        color = Color(0xAA0E1016),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.align(Alignment.BottomStart)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (config.webcamBackground == WebcamBackground.DEFAULT) {
                                    Icons.Filled.Wallpaper
                                } else {
                                    Icons.Filled.AutoAwesome
                                },
                                contentDescription = null,
                                tint = if (config.webcamBackground == WebcamBackground.DEFAULT) {
                                    Color(0xFFA6B0C6)
                                } else {
                                    MintLive
                                },
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = config.webcamBackground.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFDCE4FF)
                            )
                        }
                    }
                }

                // Live Audio Level Mini Bars at bottom-right of stage
                if (config.audioMode != AudioCaptureMode.MUTED) {
                    LiveMicBars(
                        level = micLevel,
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                }
            }

            // Bubble Size, Halo Ring, and Virtual Webcam Background Picker
            AnimatedVisibility(visible = config.facecamEnabled) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Bubble",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FacecamSize.entries.forEach { size ->
                                val selected = config.facecamSize == size
                                Surface(
                                    onClick = { if (isIdle) onSelectSize(size) },
                                    shape = CircleShape,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("bubble_size_${size.name.lowercase()}")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = size.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Halo",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FacecamRingStyle.entries.forEach { ring ->
                                val selected = config.facecamRingStyle == ring
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(Color(ring.colorArgb))
                                        .then(
                                            if (selected) {
                                                Modifier.border(2.5.dp, MaterialTheme.colorScheme.onBackground, CircleShape)
                                            } else {
                                                Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                            }
                                        )
                                        .clickable(enabled = isIdle) { onSelectRing(ring) }
                                        .testTag("bubble_ring_${ring.name.lowercase()}")
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                    WebcamBackgroundPicker(
                        selectedBackground = config.webcamBackground,
                        enabled = isIdle,
                        onSelectBackground = onSelectBackground
                    )
                }
            }
        }
    }
}

@Composable
private fun WebcamBackgroundPicker(
    selectedBackground: WebcamBackground,
    enabled: Boolean,
    onSelectBackground: (WebcamBackground) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = ElectricCobalt,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.studio_webcam_bg_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = if (selectedBackground == WebcamBackground.DEFAULT) {
                    MaterialTheme.colorScheme.surfaceVariant
                } else {
                    ElectricCobalt.copy(alpha = 0.16f)
                }
            ) {
                Text(
                    text = selectedBackground.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selectedBackground == WebcamBackground.DEFAULT) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        ElectricCobalt
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("webcam_background_picker_row")
        ) {
            items(WebcamBackground.entries, key = { it.name }) { bg ->
                val isSelected = bg == selectedBackground
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .width(78.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = enabled) { onSelectBackground(bg) }
                        .padding(vertical = 2.dp)
                        .testTag("webcam_bg_${bg.name.lowercase()}")
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = RoundedCornerShape(16.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            bg.drawableRes != null -> {
                                Image(
                                    painter = painterResource(id = bg.drawableRes),
                                    contentDescription = bg.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            bg == WebcamBackground.SOFT_BLUR -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.linearGradient(
                                                colors = listOf(
                                                    Color(0xFF233252),
                                                    Color(0xFF3E4A74),
                                                    Color(0xFF1D2438)
                                                )
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.BlurOn,
                                        contentDescription = bg.label,
                                        tint = Color(0xFFDCE4FF),
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                            else -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Videocam,
                                        contentDescription = bg.label,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        }

                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(5.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = bg.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveFacecamBubblePreview(
    useFrontCamera: Boolean,
    webcamBackground: WebcamBackground,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val useVirtualBg = webcamBackground != WebcamBackground.DEFAULT
    val latestBackground by rememberUpdatedState(webcamBackground)

    if (!useVirtualBg) {
        val previewView = remember {
            PreviewView(context).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
        }

        DisposableEffect(useFrontCamera, lifecycleOwner) {
            val providerFuture = ProcessCameraProvider.getInstance(context)
            var boundProvider: ProcessCameraProvider? = null
            val executor = ContextCompat.getMainExecutor(context)
            providerFuture.addListener({
                try {
                    val provider = providerFuture.get()
                    boundProvider = provider
                    provider.unbindAll()
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val selector = if (useFrontCamera && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }
                    provider.bindToLifecycle(lifecycleOwner, selector, preview)
                } catch (_: Exception) {
                }
            }, executor)

            onDispose {
                try {
                    boundProvider?.unbindAll()
                } catch (_: Exception) {
                }
            }
        }

        AndroidView(
            factory = { previewView },
            modifier = modifier
        )
    } else {
        val segmentedImageView = remember {
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
        }

        LaunchedEffect(webcamBackground) {
            webcamBackground.drawableRes?.let { resId ->
                if (segmentedImageView.drawable == null) {
                    segmentedImageView.setImageResource(resId)
                }
            }
        }

        DisposableEffect(useFrontCamera, lifecycleOwner) {
            val engine = FacecamBackgroundEngine(context)
            val analysisExecutor = Executors.newSingleThreadExecutor()
            val providerFuture = ProcessCameraProvider.getInstance(context)
            var boundProvider: ProcessCameraProvider? = null
            var active = true

            providerFuture.addListener({
                if (!active) return@addListener
                try {
                    val provider = providerFuture.get()
                    boundProvider = provider
                    provider.unbindAll()

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(480, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val analysis = ImageAnalysis.Builder()
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        try {
                            if (!active) return@setAnalyzer
                            val composited = engine.processFrame(
                                imageProxy = imageProxy,
                                mirrorHorizontally = useFrontCamera,
                                background = latestBackground
                            )
                            if (composited != null && active) {
                                segmentedImageView.post {
                                    if (active) {
                                        segmentedImageView.setImageBitmap(composited)
                                    }
                                }
                            }
                        } finally {
                            imageProxy.close()
                        }
                    }

                    val selector = if (useFrontCamera && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }
                    provider.bindToLifecycle(lifecycleOwner, selector, analysis)
                } catch (_: Exception) {
                }
            }, ContextCompat.getMainExecutor(context))

            onDispose {
                active = false
                try {
                    boundProvider?.unbindAll()
                } catch (_: Exception) {
                }
                try {
                    analysisExecutor.shutdownNow()
                } catch (_: Exception) {
                }
                engine.close()
            }
        }

        AndroidView(
            factory = { segmentedImageView },
            modifier = modifier
        )
    }
}

@Composable
private fun LiveMicBars(
    level: Float,
    modifier: Modifier = Modifier
) {
    val animatedLevel by animateFloatAsState(
        targetValue = level.coerceIn(0.05f, 1f),
        animationSpec = tween(70),
        label = "mic_level"
    )
    val multipliers = listOf(0.55f, 0.85f, 1.0f, 0.78f, 0.48f)
    Surface(
        color = Color(0xAA0E1016),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Icon(
                imageVector = Icons.Filled.Mic,
                contentDescription = null,
                tint = MintLive,
                modifier = Modifier.size(14.dp)
            )
            multipliers.forEach { mult ->
                val barHeight = (5f + 16f * animatedLevel * mult).dp
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(barHeight)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (animatedLevel > 0.72f) SignalVermilion else MintLive)
                )
            }
        }
    }
}

@Composable
private fun PrimaryCaptureDeck(
    recordingState: RecordingRuntimeState,
    config: RecordingConfig,
    onStartRecordingClick: () -> Unit,
    onMinimizeToChooseScreen: () -> Unit,
    onBeginCaptureNow: () -> Unit,
    onCancelStandby: () -> Unit,
    onCancelCountdown: () -> Unit,
    onPauseResumeClick: () -> Unit,
    onToggleMicMuteDuringRecording: () -> Unit,
    onStopRecordingClick: () -> Unit
) {
    when (recordingState) {
        is RecordingRuntimeState.Idle -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onStartRecordingClick,
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(vertical = 18.dp, horizontal = 24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("start_recording_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.RadioButtonChecked,
                        contentDescription = null,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.studio_start_recording),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "Minimizes HaloCast so you can choose any screen first. Control buttons automatically hide while recording — only your facecam bubble is saved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        is RecordingRuntimeState.Standby -> {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = BorderStroke(1.5.dp, ElectricCobalt),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Layers,
                            contentDescription = null,
                            tint = ElectricCobalt,
                            modifier = Modifier.size(24.dp)
                        )
                        Column {
                            Text(
                                text = "Ready — Choose Your Screen",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "Navigate to any app or screen, position your facecam bubble, then tap REC. Controls hide automatically during capture.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onMinimizeToChooseScreen,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricCobalt,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("choose_screen_button")
                        ) {
                            Text("Choose Screen", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onBeginCaptureNow,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("record_now_standby_button")
                        ) {
                            Text("REC Now", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onCancelStandby,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("cancel_standby_button")
                        ) {
                            Text("Cancel", maxLines = 1)
                        }
                    }
                }
            }
        }

        is RecordingRuntimeState.Countdown -> {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "${recordingState.secondsRemaining}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Get ready…",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "Controls will hide before capture starts",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onCancelCountdown,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("cancel_countdown_button")
                    ) {
                        Text("Cancel")
                    }
                }
            }
        }

        is RecordingRuntimeState.Recording -> {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(1.5.dp, SignalVermilion),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (recordingState.paused) "PAUSED" else "ON AIR",
                                style = MaterialTheme.typography.labelSmall,
                                color = SignalVermilion,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = formatDuration(recordingState.elapsedMs),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (config.audioMode != AudioCaptureMode.MUTED) {
                                FilledTonalIconButton(
                                    onClick = onToggleMicMuteDuringRecording,
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = if (recordingState.micMuted) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        }
                                    ),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("recording_mute_button")
                                ) {
                                    Icon(
                                        imageVector = if (recordingState.micMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                                        contentDescription = if (recordingState.micMuted) {
                                            stringResource(R.string.studio_unmute_mic)
                                        } else {
                                            stringResource(R.string.studio_mute_mic)
                                        }
                                    )
                                }
                            }

                            FilledTonalIconButton(
                                onClick = onPauseResumeClick,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("recording_pause_button")
                            ) {
                                Icon(
                                    imageVector = if (recordingState.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                    contentDescription = if (recordingState.paused) {
                                        stringResource(R.string.studio_resume_recording)
                                    } else {
                                        stringResource(R.string.studio_pause_recording)
                                    }
                                )
                            }

                            Button(
                                onClick = onStopRecordingClick,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SignalVermilion,
                                    contentColor = Color.White
                                ),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("stop_recording_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Stop,
                                    contentDescription = stringResource(R.string.studio_stop_recording)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.studio_stop_recording))
                            }
                        }
                    }

                    Text(
                        text = "Tip: While recording other apps, double-tap the facecam bubble or use the notification to pause or stop — no control buttons are saved in the video.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
            }
        }

        is RecordingRuntimeState.Finalizing -> {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Finalizing HD recording…",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioMixerCard(
    audioMode: AudioCaptureMode,
    hasMicPermission: Boolean,
    micLevel: Float,
    enabled: Boolean,
    onSelectAudioMode: (AudioCaptureMode) -> Unit,
    onRequestMicPermission: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (audioMode == AudioCaptureMode.MUTED) Icons.Filled.MicOff else Icons.Filled.Mic,
                        contentDescription = null,
                        tint = if (audioMode == AudioCaptureMode.MUTED) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MintLive
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.studio_audio_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                if (!hasMicPermission && audioMode != AudioCaptureMode.MUTED) {
                    Surface(
                        onClick = onRequestMicPermission,
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.testTag("grant_mic_chip")
                    ) {
                        Text(
                            text = stringResource(R.string.studio_grant_mic),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                } else {
                    Text(
                        text = audioMode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AudioCaptureMode.entries.forEach { mode ->
                    val selected = audioMode == mode
                    FilterChip(
                        selected = selected,
                        onClick = { if (enabled) onSelectAudioMode(mode) },
                        enabled = enabled,
                        label = { Text(mode.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer
                        ),
                        modifier = Modifier.testTag("audio_mode_${mode.name.lowercase()}")
                    )
                }
            }

            // Full-width horizontal input meter when mic is enabled
            if (audioMode != AudioCaptureMode.MUTED && hasMicPermission) {
                val animatedFill by animateFloatAsState(
                    targetValue = micLevel.coerceIn(0.03f, 1f),
                    animationSpec = tween(75),
                    label = "horizontal_mic"
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedFill)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(MintLive, ElectricCobalt, SignalVermilion)
                                )
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun DestinationSelectorCard(
    destination: StorageDestination,
    enabled: Boolean,
    onSelectDestination: (StorageDestination) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.studio_destination_title),
                style = MaterialTheme.typography.titleMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DestinationOptionTile(
                    icon = Icons.Filled.PhoneAndroid,
                    title = stringResource(R.string.studio_destination_local),
                    subtitle = "Movies/HaloCast",
                    selected = destination == StorageDestination.LOCAL,
                    accent = MintLive,
                    enabled = enabled,
                    onClick = { onSelectDestination(StorageDestination.LOCAL) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("destination_local_card")
                )
                DestinationOptionTile(
                    icon = Icons.Filled.CloudDone,
                    title = stringResource(R.string.studio_destination_cloud),
                    subtitle = "Sync + Share Link",
                    selected = destination == StorageDestination.CLOUD,
                    accent = ElectricCobalt,
                    enabled = enabled,
                    onClick = { onSelectDestination(StorageDestination.CLOUD) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("destination_cloud_card")
                )
            }
        }
    }
}

@Composable
private fun DestinationOptionTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptureSpecsCard(
    config: RecordingConfig,
    enabled: Boolean,
    onSelectResolution: (CaptureResolution) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSelectCountdown: (Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.studio_quality_title),
                style = MaterialTheme.typography.titleMedium
            )

            // Resolution
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CaptureResolution.entries.forEach { res ->
                    FilterChip(
                        selected = config.resolution == res,
                        onClick = { if (enabled) onSelectResolution(res) },
                        enabled = enabled,
                        label = { Text(res.label) },
                        modifier = Modifier.testTag("resolution_${res.name.lowercase()}")
                    )
                }
            }

            // FPS + Countdown row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(30, 60).forEach { fps ->
                    FilterChip(
                        selected = config.fps == fps,
                        onClick = { if (enabled) onSelectFps(fps) },
                        enabled = enabled,
                        label = { Text("${fps}fps") },
                        modifier = Modifier.testTag("fps_$fps")
                    )
                }
                listOf(0 to "No Timer", 3 to "3s Timer", 5 to "5s Timer").forEach { (sec, label) ->
                    FilterChip(
                        selected = config.countdownSec == sec,
                        onClick = { if (enabled) onSelectCountdown(sec) },
                        enabled = enabled,
                        label = { Text(label) },
                        modifier = Modifier.testTag("countdown_$sec")
                    )
                }
            }
        }
    }
}
