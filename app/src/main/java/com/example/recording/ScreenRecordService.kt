package com.example.recording

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AudioCaptureMode
import com.example.data.CaptureResolution
import com.example.data.FacecamRingStyle
import com.example.data.FacecamSize
import com.example.data.RecordingConfig
import com.example.data.StorageDestination
import com.example.data.WebcamBackground
import com.example.data.formatDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ScreenRecordService : Service() {

    companion object {
        private const val TAG = "ScreenRecordService"
        private const val CHANNEL_ID = "halocast_screen_record"
        private const val NOTIFICATION_ID = 4101
        private const val SAVED_NOTIFICATION_ID = 4102

        const val ACTION_PREPARE = "com.example.action.RECORD_PREPARE"
        const val ACTION_BEGIN_CAPTURE = "com.example.action.RECORD_BEGIN_CAPTURE"
        const val ACTION_CANCEL_STANDBY = "com.example.action.RECORD_CANCEL_STANDBY"
        const val ACTION_PAUSE_RESUME = "com.example.action.RECORD_PAUSE_RESUME"
        const val ACTION_TOGGLE_MIC = "com.example.action.RECORD_TOGGLE_MIC"
        const val ACTION_STOP = "com.example.action.RECORD_STOP"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val EXTRA_RESOLUTION = "extra_resolution"
        private const val EXTRA_FPS = "extra_fps"
        private const val EXTRA_BITRATE_MBPS = "extra_bitrate_mbps"
        private const val EXTRA_AUDIO_MODE = "extra_audio_mode"
        private const val EXTRA_FACECAM_ENABLED = "extra_facecam_enabled"
        private const val EXTRA_FRONT_CAMERA = "extra_front_camera"
        private const val EXTRA_FACECAM_SIZE = "extra_facecam_size"
        private const val EXTRA_FACECAM_RING = "extra_facecam_ring"
        private const val EXTRA_WEBCAM_BACKGROUND = "extra_webcam_background"
        private const val EXTRA_COUNTDOWN_SEC = "extra_countdown_sec"
        private const val EXTRA_DESTINATION = "extra_destination"

        fun createPrepareIntent(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            config: RecordingConfig
        ): Intent = Intent(context, ScreenRecordService::class.java).apply {
            action = ACTION_PREPARE
            putExtra(EXTRA_RESULT_CODE, resultCode)
            putExtra(EXTRA_RESULT_DATA, resultData)
            putExtra(EXTRA_RESOLUTION, config.resolution.name)
            putExtra(EXTRA_FPS, config.fps)
            putExtra(EXTRA_BITRATE_MBPS, config.bitrateMbps)
            putExtra(EXTRA_AUDIO_MODE, config.audioMode.name)
            putExtra(EXTRA_FACECAM_ENABLED, config.facecamEnabled)
            putExtra(EXTRA_FRONT_CAMERA, config.useFrontCamera)
            putExtra(EXTRA_FACECAM_SIZE, config.facecamSize.name)
            putExtra(EXTRA_FACECAM_RING, config.facecamRingStyle.name)
            putExtra(EXTRA_WEBCAM_BACKGROUND, config.webcamBackground.name)
            putExtra(EXTRA_COUNTDOWN_SEC, config.countdownSec)
            putExtra(EXTRA_DESTINATION, config.destination.name)
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null
    private var outputHandle: VideoOutputHandle? = null
    private var overlayController: FloatingFacecamController? = null

    private var activeConfig: RecordingConfig = RecordingConfig()
    private var captureWidth: Int = 1080
    private var captureHeight: Int = 1920
    private var isStandby = false
    private var isRecordingActive = false
    private var isPaused = false
    private var isMicMuted = false
    private var isFacecamVisible = true
    private var accumulatedElapsedMs = 0L
    private var segmentStartRealtimeMs = 0L
    private var timerJob: Job? = null
    private var countdownJob: Job? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped externally (status bar chip or screen lock)")
            if (isRecordingActive) {
                stopAndFinalizeRecording()
            } else if (isStandby || countdownJob?.isActive == true) {
                cancelStandbyAndStop()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREPARE -> handlePrepare(intent)
            ACTION_BEGIN_CAPTURE -> handleBeginCapture()
            ACTION_CANCEL_STANDBY -> cancelStandbyAndStop()
            ACTION_PAUSE_RESUME -> handlePauseResume()
            ACTION_TOGGLE_MIC -> handleToggleMic()
            ACTION_STOP -> stopAndFinalizeRecording()
        }
        return START_NOT_STICKY
    }

    /**
     * Arms MediaProjection + Floating Facecam & Start pill WITHOUT starting MediaRecorder yet,
     * allowing the user to navigate to any screen/app before beginning capture.
     */
    private fun handlePrepare(intent: Intent) {
        if (isRecordingActive || isStandby) return

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            RecordingStateHolder.emitError("Screen capture permission was not granted.")
            RecordingStateHolder.updateState(RecordingRuntimeState.Idle)
            stopSelf()
            return
        }

        val config = RecordingConfig(
            resolution = CaptureResolution.fromRaw(intent.getStringExtra(EXTRA_RESOLUTION)),
            fps = intent.getIntExtra(EXTRA_FPS, 30),
            bitrateMbps = intent.getIntExtra(EXTRA_BITRATE_MBPS, 12),
            audioMode = AudioCaptureMode.fromRaw(intent.getStringExtra(EXTRA_AUDIO_MODE)),
            facecamEnabled = intent.getBooleanExtra(EXTRA_FACECAM_ENABLED, true),
            useFrontCamera = intent.getBooleanExtra(EXTRA_FRONT_CAMERA, true),
            facecamSize = FacecamSize.fromRaw(intent.getStringExtra(EXTRA_FACECAM_SIZE)),
            facecamRingStyle = FacecamRingStyle.fromRaw(intent.getStringExtra(EXTRA_FACECAM_RING)),
            webcamBackground = WebcamBackground.fromRaw(intent.getStringExtra(EXTRA_WEBCAM_BACKGROUND)),
            countdownSec = intent.getIntExtra(EXTRA_COUNTDOWN_SEC, 3),
            destination = StorageDestination.fromRaw(intent.getStringExtra(EXTRA_DESTINATION))
        )
        activeConfig = config
        isFacecamVisible = config.facecamEnabled
        isPaused = false
        isMicMuted = config.audioMode == AudioCaptureMode.MUTED

        // Android 14+ requirement: startForeground with mediaProjection FGS type BEFORE getMediaProjection
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildStandbyNotification(),
                computeForegroundServiceTypes(config)
            )
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            RecordingStateHolder.emitError("Could not start screen recording service: ${e.localizedMessage}")
            RecordingStateHolder.updateState(RecordingRuntimeState.Idle)
            stopSelf()
            return
        }

        try {
            val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = projectionManager.getMediaProjection(resultCode, resultData)
                ?: throw IllegalStateException("MediaProjection session returned null")

            mediaProjection = projection
            // Mandatory on Android 14+: register callback BEFORE createVirtualDisplay
            projection.registerCallback(projectionCallback, mainHandler)

            isStandby = true
            RecordingStateHolder.updateState(RecordingRuntimeState.Standby(config))

            overlayController = FloatingFacecamController(
                context = this,
                onStartCapture = { handleBeginCapture() },
                onCancelStandby = { cancelStandbyAndStop() },
                onCancelCountdown = { cancelCountdownReturnToStandby() },
                onDoubleTapBubbleToPause = {
                    if (isRecordingActive && !isPaused) {
                        handlePauseResume()
                    }
                },
                onResumeCapture = {
                    if (isRecordingActive && isPaused) {
                        handlePauseResume()
                    }
                },
                onToggleMic = { handleToggleMic() },
                onStopCapture = { stopAndFinalizeRecording() },
                onToggleFacecam = { visible ->
                    isFacecamVisible = visible
                    activeConfig = activeConfig.copy(facecamEnabled = visible)
                }
            ).also {
                it.showStandby(
                    facecamEnabled = config.facecamEnabled,
                    frontCamera = config.useFrontCamera,
                    size = config.facecamSize,
                    ringStyle = config.facecamRingStyle,
                    audioMode = config.audioMode,
                    webcamBackground = config.webcamBackground
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to arm MediaProjection", e)
            cleanupRecorderAndProjection(abortFile = false)
            RecordingStateHolder.emitError("Could not prepare screen recorder: ${e.localizedMessage ?: "Unknown error"}")
            RecordingStateHolder.updateState(RecordingRuntimeState.Idle)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /**
     * Triggered from the user's chosen screen (via floating REC pill or notification).
     * Runs optional countdown, COMPLETELY HIDES all control buttons, waits for a clean frame,
     * and starts MediaRecorder so ONLY the screen + circular facecam bubble are recorded.
     */
    private fun handleBeginCapture() {
        if (!isStandby || isRecordingActive || countdownJob?.isActive == true) return
        val projection = mediaProjection
        if (projection == null) {
            RecordingStateHolder.emitError("Screen capture session expired. Please launch again.")
            cancelStandbyAndStop()
            return
        }

        countdownJob = serviceScope.launch {
            val countdownSec = activeConfig.countdownSec.coerceIn(0, 5)
            for (remaining in countdownSec downTo 1) {
                RecordingStateHolder.updateState(RecordingRuntimeState.Countdown(remaining))
                overlayController?.showCountdown(remaining)
                delay(1000L)
            }

            // CRITICAL: Remove floating control buttons completely BEFORE MediaRecorder captures a single frame
            overlayController?.enterActiveRecordingMode()
            // Allow SurfaceFlinger to composite a clean display frame without the controls pill
            delay(180L)

            startActualRecording(projection)
        }
    }

    private fun cancelCountdownReturnToStandby() {
        countdownJob?.cancel()
        countdownJob = null
        if (isStandby && !isRecordingActive) {
            RecordingStateHolder.updateState(RecordingRuntimeState.Standby(activeConfig))
            overlayController?.showStandby(
                facecamEnabled = isFacecamVisible,
                frontCamera = activeConfig.useFrontCamera,
                size = activeConfig.facecamSize,
                ringStyle = activeConfig.facecamRingStyle,
                audioMode = activeConfig.audioMode,
                webcamBackground = overlayController?.activeBackground ?: activeConfig.webcamBackground
            )
        }
    }

    private fun cancelStandbyAndStop() {
        countdownJob?.cancel()
        countdownJob = null
        isStandby = false
        overlayController?.dismiss()
        overlayController = null
        cleanupRecorderAndProjection(abortFile = false)
        RecordingStateHolder.updateState(RecordingRuntimeState.Idle)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startActualRecording(projection: MediaProjection) {
        val config = activeConfig
        try {
            val (screenW, screenH, densityDpi) = resolveCaptureMetrics(config.resolution)
            captureWidth = screenW
            captureHeight = screenH

            val handle = MediaFileHelper.createVideoOutput(this)
            outputHandle = handle

            val hasMicPermission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val recordAudio = config.audioMode != AudioCaptureMode.MUTED && hasMicPermission

            val recorder = createMediaRecorder().apply {
                if (recordAudio) {
                    val audioSource = when (config.audioMode) {
                        AudioCaptureMode.VOICE_ISOLATION -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
                        else -> MediaRecorder.AudioSource.MIC
                    }
                    setAudioSource(audioSource)
                }
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(handle.parcelFileDescriptor.fileDescriptor)
                setVideoSize(captureWidth, captureHeight)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoEncodingBitRate(config.bitrateMbps * 1_000_000)
                setVideoFrameRate(config.fps)
                if (recordAudio) {
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioEncodingBitRate(160_000)
                    setAudioSamplingRate(48_000)
                }
                prepare()
            }
            mediaRecorder = recorder

            virtualDisplay = projection.createVirtualDisplay(
                "HaloCastCapture",
                captureWidth,
                captureHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                mainHandler
            )

            recorder.start()
            isStandby = false
            isRecordingActive = true
            isPaused = false
            accumulatedElapsedMs = 0L
            segmentStartRealtimeMs = SystemClock.elapsedRealtime()

            startTimerLoop()
            emitLiveState()
            updateRecordingNotification()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start screen recording", e)
            isStandby = false
            overlayController?.dismiss()
            overlayController = null
            cleanupRecorderAndProjection(abortFile = true)
            RecordingStateHolder.emitError("Recording failed to start: ${e.localizedMessage ?: "Unknown error"}")
            RecordingStateHolder.updateState(RecordingRuntimeState.Idle)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun handlePauseResume() {
        if (!isRecordingActive) return
        val recorder = mediaRecorder ?: return
        if (!isPaused) {
            // Pause FIRST so no frame with the floating Resume/Stop pill is ever captured
            try {
                accumulatedElapsedMs += (SystemClock.elapsedRealtime() - segmentStartRealtimeMs)
                recorder.pause()
                isPaused = true
                emitLiveState()
                updateRecordingNotification()
                serviceScope.launch {
                    delay(80L)
                    if (isRecordingActive && isPaused) {
                        overlayController?.showPausedControls(currentElapsedMs(), isMicMuted)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Pause failed: ${e.message}")
            }
        } else {
            // Hide controls FIRST, wait for clean frame, THEN resume MediaRecorder
            serviceScope.launch {
                overlayController?.enterActiveRecordingMode()
                delay(180L)
                if (!isRecordingActive || !isPaused) return@launch
                try {
                    recorder.resume()
                    segmentStartRealtimeMs = SystemClock.elapsedRealtime()
                    isPaused = false
                    emitLiveState()
                    updateRecordingNotification()
                } catch (e: Exception) {
                    Log.w(TAG, "Resume failed: ${e.message}")
                }
            }
        }
    }

    private fun handleToggleMic() {
        if (!isRecordingActive || activeConfig.audioMode == AudioCaptureMode.MUTED) return
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            isMicMuted = !isMicMuted
            audioManager.isMicrophoneMute = isMicMuted
            overlayController?.updatePausedMicState(isMicMuted)
            emitLiveState()
            updateRecordingNotification()
        } catch (e: Exception) {
            Log.w(TAG, "Mic mute toggle failed: ${e.message}")
        }
    }

    private fun currentElapsedMs(): Long {
        return if (isPaused) {
            accumulatedElapsedMs
        } else {
            accumulatedElapsedMs + (SystemClock.elapsedRealtime() - segmentStartRealtimeMs)
        }
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive && isRecordingActive) {
                emitLiveState()
                updateRecordingNotification()
                delay(1000L)
            }
        }
    }

    private fun emitLiveState() {
        if (!isRecordingActive) return
        RecordingStateHolder.updateState(
            RecordingRuntimeState.Recording(
                elapsedMs = currentElapsedMs(),
                paused = isPaused,
                micMuted = isMicMuted,
                facecamVisible = isFacecamVisible,
                config = activeConfig
            )
        )
    }

    private fun stopAndFinalizeRecording() {
        countdownJob?.cancel()
        countdownJob = null

        if (!isRecordingActive) {
            cancelStandbyAndStop()
            return
        }

        isRecordingActive = false
        isStandby = false
        timerJob?.cancel()
        timerJob = null
        val finalElapsed = currentElapsedMs()
        RecordingStateHolder.updateState(RecordingRuntimeState.Finalizing)

        if (isMicMuted) {
            try {
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                audioManager.isMicrophoneMute = false
            } catch (_: Exception) {
            }
            isMicMuted = false
        }

        val handle = outputHandle
        val configSnapshot = activeConfig
        val wSnapshot = captureWidth
        val hSnapshot = captureHeight

        // Stop MediaRecorder BEFORE tearing down anything on screen so no stop-UI artifacts enter the video
        serviceScope.launch {
            var recorderStoppedCleanly = false
            withContext(Dispatchers.IO) {
                try {
                    mediaRecorder?.stop()
                    recorderStoppedCleanly = true
                } catch (e: Exception) {
                    Log.w(TAG, "MediaRecorder.stop() threw (recording may be too short): ${e.message}")
                }
            }

            overlayController?.dismiss()
            overlayController = null

            withContext(Dispatchers.IO) {
                cleanupRecorderAndProjection(abortFile = !recorderStoppedCleanly)

                if (recorderStoppedCleanly && handle != null) {
                    MediaFileHelper.finalizeVideoOutput(this@ScreenRecordService, handle)
                    val meta = MediaFileHelper.extractMetadata(
                        context = this@ScreenRecordService,
                        uri = handle.uri,
                        fallbackDurationMs = finalElapsed,
                        fallbackWidth = wSnapshot,
                        fallbackHeight = hSnapshot
                    )
                    val stamp = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date())
                    val title = "HaloCast • $stamp"
                    RecordingStateHolder.emitCompletedCapture(
                        CompletedCapture(
                            title = title,
                            localUri = handle.uri.toString(),
                            durationMs = meta.durationMs,
                            fileSizeBytes = meta.fileSizeBytes,
                            width = meta.width,
                            height = meta.height,
                            fps = configSnapshot.fps,
                            audioMode = configSnapshot.audioMode,
                            facecamEnabled = isFacecamVisible,
                            destination = configSnapshot.destination,
                            thumbnailBase64 = meta.thumbnailBase64
                        )
                    )
                    postSavedNotification(title, meta.durationMs)
                } else {
                    RecordingStateHolder.emitError("Recording was too short to save.")
                }
            }
            RecordingStateHolder.updateState(RecordingRuntimeState.Idle)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun cleanupRecorderAndProjection(abortFile: Boolean) {
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null

        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        if (abortFile) {
            outputHandle?.let { MediaFileHelper.abortVideoOutput(this, it) }
        }
        outputHandle = null
    }

    private fun createMediaRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
    }

    private fun computeForegroundServiceTypes(config: RecordingConfig): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val hasCamera = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (config.facecamEnabled && hasCamera) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            val hasMic = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (config.audioMode != AudioCaptureMode.MUTED && hasMic) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
        }
        return types
    }

    private fun resolveCaptureMetrics(preset: CaptureResolution): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val densityDpi = resources.displayMetrics.densityDpi
        val (rawW, rawH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }

        val targetShortEdge = preset.shortEdgePx
        val (scaledW, scaledH) = if (targetShortEdge > 0) {
            val currentShort = minOf(rawW, rawH).coerceAtLeast(1)
            val scale = (targetShortEdge.toFloat() / currentShort.toFloat()).coerceAtMost(1f)
            (rawW * scale).toInt() to (rawH * scale).toInt()
        } else {
            val currentShort = minOf(rawW, rawH).coerceAtLeast(1)
            val scale = (1440f / currentShort.toFloat()).coerceAtMost(1f)
            (rawW * scale).toInt() to (rawH * scale).toInt()
        }

        val evenW = (scaledW and 1.inv()).coerceAtLeast(360)
        val evenH = (scaledH and 1.inv()).coerceAtLeast(360)
        return Triple(evenW, evenH, densityDpi)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active screen capture controls"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildStandbyNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val beginIntent = PendingIntent.getService(
            this,
            10,
            Intent(this, ScreenRecordService::class.java).apply { action = ACTION_BEGIN_CAPTURE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, ScreenRecordService::class.java).apply { action = ACTION_CANCEL_STANDBY },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notification_standby_title))
            .setContentText(getString(R.string.notification_standby_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_media_play,
                getString(R.string.studio_start_recording),
                beginIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelIntent
            )
            .build()
    }

    private fun buildRecordingNotification(paused: Boolean, elapsedMs: Long): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScreenRecordService::class.java).apply { action = ACTION_PAUSE_RESUME },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ScreenRecordService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = if (paused) {
            getString(R.string.notification_paused_title)
        } else {
            getString(R.string.notification_recording_title)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("$title • ${formatDuration(elapsedMs)}")
            .setContentText(getString(R.string.notification_recording_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                if (paused) getString(R.string.studio_resume_recording) else getString(R.string.studio_pause_recording),
                pauseIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.studio_stop_recording),
                stopIntent
            )

        if (activeConfig.audioMode != AudioCaptureMode.MUTED) {
            val muteIntent = PendingIntent.getService(
                this,
                3,
                Intent(this, ScreenRecordService::class.java).apply { action = ACTION_TOGGLE_MIC },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(
                android.R.drawable.ic_lock_silent_mode,
                if (isMicMuted) "Unmute" else "Mute",
                muteIntent
            )
        }

        return builder.build()
    }

    private fun updateRecordingNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildRecordingNotification(isPaused, currentElapsedMs()))
    }

    private fun postSavedNotification(title: String, durationMs: Long) {
        try {
            val openIntent = PendingIntent.getActivity(
                this,
                20,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Saved: $title")
                .setContentText("Duration ${formatDuration(durationMs)} • Tap to review or share")
                .setAutoCancel(true)
                .setContentIntent(openIntent)
                .build()
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(SAVED_NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        countdownJob?.cancel()
        timerJob?.cancel()
        overlayController?.dismiss()
        cleanupRecorderAndProjection(abortFile = false)
        serviceScope.cancel()
        super.onDestroy()
    }
}
