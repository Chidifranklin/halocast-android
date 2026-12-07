package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.AudioCaptureMode
import com.example.data.RecordingItem
import com.example.data.SharedRecordingItem
import com.example.data.formatDuration
import com.example.data.formatFileSize
import com.example.recording.MediaFileHelper
import com.example.ui.theme.ElectricCobalt
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MintLive
import com.example.ui.theme.SignalVermilion
import com.example.viewmodel.TransferProgress
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun RecordingDetailScreen(
    recording: RecordingItem,
    cachedCloudFile: File?,
    transferProgress: TransferProgress?,
    onBack: () -> Unit,
    onSaveDetails: (String, String) -> Unit,
    onUploadToCloud: () -> Unit,
    onLoadFromCloud: () -> Unit,
    onToggleShareLink: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var titleInput by remember(recording.id, recording.title) { mutableStateOf(recording.title) }
    var notesInput by remember(recording.id, recording.notes) { mutableStateOf(recording.notes.orEmpty()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val localReadable = remember(recording.localUri) {
        MediaFileHelper.isLocalUriReadable(context, recording.localUri)
    }
    val playableUri: Uri? = remember(localReadable, recording.localUri, cachedCloudFile) {
        when {
            localReadable && !recording.localUri.isNullOrBlank() -> Uri.parse(recording.localUri)
            cachedCloudFile != null && cachedCloudFile.exists() -> Uri.fromFile(cachedCloudFile)
            else -> null
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Recording?") },
            text = { Text("This removes \"${recording.title}\" from your HaloCast cloud library and local storage.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_delete_recording_button")
                ) {
                    Text(stringResource(R.string.detail_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("detail_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.detail_back)
                        )
                    }
                    Text(
                        text = "Cast Studio",
                        style = MaterialTheme.typography.titleLarge
                    )
                }

                IconButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier.testTag("detail_delete_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.detail_delete),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            // Video Player Card
            StudioVideoPlayerCard(
                playableUri = playableUri,
                thumbnailBase64 = recording.thumbnailBase64,
                durationMs = recording.durationMs,
                cloudVideoStored = recording.cloudVideoStored,
                transferProgress = transferProgress,
                onLoadFromCloud = onLoadFromCloud
            )

            // Spec Summary Strip
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${recording.width}×${recording.height} • ${recording.fps}fps",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = AudioCaptureMode.fromRaw(recording.audioMode).label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MintLive
                    )
                    Text(
                        text = formatFileSize(recording.fileSizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Cloud & Easy Sharing Card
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.detail_share_link_label),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (recording.shareEnabled) {
                                    "Anyone signed in with this link can watch"
                                } else {
                                    "Turn on to generate a HaloCast share link"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = recording.shareEnabled,
                            onCheckedChange = { onToggleShareLink(it) },
                            modifier = Modifier.testTag("toggle_share_link_switch")
                        )
                    }

                    if (recording.shareEnabled && !recording.shareLink().isNullOrBlank()) {
                        val link = recording.shareLink()!!
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Link,
                                        contentDescription = null,
                                        tint = ElectricCobalt,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = link,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("HaloCast Share Link", link))
                                        onNotify("Share link copied to clipboard!")
                                    },
                                    modifier = Modifier.testTag("copy_share_link_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = stringResource(R.string.detail_copy_link)
                                    )
                                }
                            }
                        }
                    }

                    if (transferProgress != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${transferProgress.label} ${(transferProgress.progress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCobalt
                            )
                            LinearProgressIndicator(
                                progress = { transferProgress.progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!recording.cloudVideoStored && localReadable) {
                            FilledTonalButton(
                                onClick = onUploadToCloud,
                                enabled = transferProgress == null,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("detail_upload_cloud_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CloudUpload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.detail_save_cloud))
                            }
                        }

                        Button(
                            onClick = {
                                when {
                                    localReadable && !recording.localUri.isNullOrBlank() -> {
                                        MediaFileHelper.shareVideoUri(
                                            context,
                                            Uri.parse(recording.localUri),
                                            recording.title
                                        )
                                    }
                                    cachedCloudFile != null && cachedCloudFile.exists() -> {
                                        MediaFileHelper.shareVideoFile(
                                            context,
                                            cachedCloudFile,
                                            recording.title
                                        )
                                    }
                                    recording.shareEnabled && !recording.shareLink().isNullOrBlank() -> {
                                        MediaFileHelper.shareTextLink(
                                            context,
                                            recording.title,
                                            recording.shareLink()!!
                                        )
                                    }
                                    else -> {
                                        onNotify("Load from Cloud first or enable a Share Link.")
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("detail_share_video_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.detail_share_video))
                        }
                    }
                }
            }

            // Editable Title & Notes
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
                    OutlinedTextField(
                        value = titleInput,
                        onValueChange = { if (it.length <= 120) titleInput = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.detail_title_label)) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_title_input")
                    )
                    OutlinedTextField(
                        value = notesInput,
                        onValueChange = { if (it.length <= 1000) notesInput = it },
                        minLines = 3,
                        maxLines = 5,
                        label = { Text(stringResource(R.string.detail_notes_label)) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("detail_notes_input")
                    )
                    OutlinedButton(
                        onClick = { onSaveDetails(titleInput, notesInput) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .align(Alignment.End)
                            .testTag("detail_save_details_button")
                    ) {
                        Text(stringResource(R.string.detail_save_changes))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
fun SharedRecordingViewerScreen(
    shared: SharedRecordingItem,
    cachedFile: File?,
    transferProgress: TransferProgress?,
    onBack: () -> Unit,
    onLoadFromCloud: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val playableUri = remember(cachedFile) {
        cachedFile?.takeIf { it.exists() }?.let { Uri.fromFile(it) }
    }

    LaunchedEffect(shared.id, shared.cloudVideoStored) {
        if (shared.cloudVideoStored && playableUri == null && transferProgress == null) {
            onLoadFromCloud()
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("shared_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.detail_back)
                    )
                }
                Column {
                    Text(
                        text = shared.title,
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Shared by ${shared.ownerName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            StudioVideoPlayerCard(
                playableUri = playableUri,
                thumbnailBase64 = shared.thumbnailBase64,
                durationMs = shared.durationMs,
                cloudVideoStored = shared.cloudVideoStored,
                transferProgress = transferProgress,
                onLoadFromCloud = onLoadFromCloud
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Visibility,
                            contentDescription = null,
                            tint = ElectricCobalt,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "${shared.viewCount} views  •  ${shared.width}×${shared.height} • ${shared.fps}fps",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!shared.notes.isNullOrBlank()) {
                        Text(
                            text = shared.notes,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (!shared.cloudVideoStored) {
                        Text(
                            text = "This recording's video file exceeds cloud streaming size and is hosted on the creator's device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioVideoPlayerCard(
    playableUri: Uri?,
    thumbnailBase64: String?,
    durationMs: Long,
    cloudVideoStored: Boolean,
    transferProgress: TransferProgress?,
    onLoadFromCloud: () -> Unit
) {
    val thumbBitmap = remember(thumbnailBase64) { decodeBase64Bitmap(thumbnailBase64) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableIntStateOf(0) }
    var totalDurationMs by remember(durationMs) { mutableIntStateOf(durationMs.toInt().coerceAtLeast(1)) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }

    LaunchedEffect(isPlaying, videoViewRef) {
        while (isPlaying) {
            val view = videoViewRef
            if (view != null) {
                try {
                    positionMs = view.currentPosition
                    if (!view.isPlaying && positionMs >= totalDurationMs - 250) {
                        isPlaying = false
                    }
                } catch (_: Exception) {
                }
            }
            delay(200L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                videoViewRef?.stopPlayback()
            } catch (_: Exception) {
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0xFF0B0D14),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
                    .background(Color(0xFF0B0D14)),
                contentAlignment = Alignment.Center
            ) {
                if (playableUri != null) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoURI(playableUri)
                                setOnPreparedListener { mp ->
                                    mediaPlayerRef = mp
                                    totalDurationMs = mp.duration.coerceAtLeast(1)
                                    seekTo(1)
                                }
                                setOnCompletionListener {
                                    isPlaying = false
                                    positionMs = 0
                                }
                                videoViewRef = this
                            }
                        },
                        update = { view ->
                            videoViewRef = view
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    if (thumbBitmap != null) {
                        Image(
                            bitmap = thumbBitmap,
                            contentDescription = "Recording preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0x880E1016))
                        )
                    }
                    if (cloudVideoStored) {
                        Button(
                            onClick = onLoadFromCloud,
                            enabled = transferProgress == null,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.testTag("load_cloud_video_button")
                        ) {
                            Icon(imageVector = Icons.Filled.CloudDownload, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.detail_download_cloud))
                        }
                    } else {
                        Text(
                            text = "Local video file not available on this device",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                    }
                }
            }

            // Custom Loom-style Transport Controls
            if (playableUri != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF151822))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Slider(
                        value = positionMs.toFloat().coerceIn(0f, totalDurationMs.toFloat()),
                        onValueChange = { value ->
                            positionMs = value.toInt()
                            videoViewRef?.seekTo(positionMs)
                        },
                        valueRange = 0f..totalDurationMs.toFloat().coerceAtLeast(1f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                onClick = {
                                    val view = videoViewRef ?: return@Surface
                                    if (isPlaying) {
                                        view.pause()
                                        isPlaying = false
                                    } else {
                                        view.start()
                                        try {
                                            mediaPlayerRef?.playbackParams =
                                                mediaPlayerRef?.playbackParams?.setSpeed(playbackSpeed)
                                                    ?: return@Surface
                                        } catch (_: Exception) {
                                        }
                                        isPlaying = true
                                    }
                                },
                                shape = CircleShape,
                                color = SignalVermilion,
                                modifier = Modifier
                                    .size(42.dp)
                                    .testTag("player_play_pause_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = Color.White
                                    )
                                }
                            }

                            Text(
                                text = "${formatDuration(positionMs.toLong())} / ${formatDuration(totalDurationMs.toLong())}",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White
                            )
                        }

                        // Loom-style playback speed selector (1.0x / 1.25x / 1.5x / 2.0x)
                        val speeds = listOf(1.0f, 1.25f, 1.5f, 2.0f)
                        Surface(
                            onClick = {
                                val nextIdx = (speeds.indexOf(playbackSpeed) + 1) % speeds.size
                                playbackSpeed = speeds[nextIdx]
                                try {
                                    mediaPlayerRef?.let { mp ->
                                        if (isPlaying) {
                                            mp.playbackParams = mp.playbackParams.setSpeed(playbackSpeed)
                                        }
                                    }
                                } catch (_: Exception) {
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF262C3D),
                            modifier = Modifier.testTag("player_speed_button")
                        ) {
                            Text(
                                text = "${playbackSpeed}x",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
