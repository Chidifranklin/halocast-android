package com.example.recording

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.util.Size
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.example.data.AudioCaptureMode
import com.example.data.FacecamRingStyle
import com.example.data.FacecamSize
import com.example.data.WebcamBackground
import com.example.data.formatDuration
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

private class OverlayLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    fun start() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun destroy() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}

/**
 * Manages TWO strictly separate overlay windows so recording controls NEVER appear in saved videos:
 *
 * 1. Facecam Bubble Window (bubbleRoot):
 *    Pure circular CameraX facecam bubble with glowing halo ring. Always draggable.
 *    This is the ONLY overlay window present while MediaRecorder is actively capturing.
 *
 * 2. Studio Controls Pill Window (controlsRoot):
 *    Shown ONLY during Standby (Start / Cancel), Countdown (3-2-1), or Paused (Resume / Mute / Stop).
 *    Completely removed from WindowManager BEFORE MediaRecorder starts or resumes,
 *    ensuring zero Pause/Stop buttons or black boxes are ever captured into the final video.
 */
class FloatingFacecamController(
    private val context: Context,
    private val onStartCapture: () -> Unit,
    private val onCancelStandby: () -> Unit,
    private val onCancelCountdown: () -> Unit,
    private val onDoubleTapBubbleToPause: () -> Unit,
    private val onResumeCapture: () -> Unit,
    private val onToggleMic: () -> Unit,
    private val onStopCapture: () -> Unit,
    private val onToggleFacecam: (Boolean) -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    // Window 1: Pure circular facecam bubble (only element recorded into the video)
    private var bubbleRoot: FrameLayout? = null
    private var previewView: PreviewView? = null
    private var segmentedView: ImageView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    // Window 2: Completely separate controls pill (removed during active video capture)
    private var controlsRoot: View? = null
    private var controlsParams: WindowManager.LayoutParams? = null
    private var countdownLabel: TextView? = null
    private var pausedTimerLabel: TextView? = null
    private var pausedMicBtn: TextView? = null

    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var backgroundEngine: FacecamBackgroundEngine? = null
    private var analysisExecutor: ExecutorService? = null
    private var useFrontCamera: Boolean = true
    private var facecamVisible: Boolean = true
    private var hasCameraPermission: Boolean = false
    private var isActivelyRecording: Boolean = false
    private var currentRingColor: Int = FacecamRingStyle.VERMILION.colorArgb
    private var currentAudioMode: AudioCaptureMode = AudioCaptureMode.STUDIO_MIC
    @Volatile
    private var currentBackground: WebcamBackground = WebcamBackground.DEFAULT

    val activeBackground: WebcamBackground
        get() = currentBackground

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    /**
     * Attaches the circular facecam bubble (if enabled) and the Standby Start/Cancel pill
     * so the user can navigate to any app or screen before starting capture.
     */
    fun showStandby(
        facecamEnabled: Boolean,
        frontCamera: Boolean,
        size: FacecamSize,
        ringStyle: FacecamRingStyle,
        audioMode: AudioCaptureMode,
        webcamBackground: WebcamBackground
    ) {
        if (!Settings.canDrawOverlays(context)) return

        useFrontCamera = frontCamera
        facecamVisible = facecamEnabled
        currentRingColor = ringStyle.colorArgb
        currentAudioMode = audioMode
        currentBackground = webcamBackground
        isActivelyRecording = false
        hasCameraPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (bubbleRoot == null) {
            attachFacecamBubbleWindow(size)
        }
        showStandbyControlsPill()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachFacecamBubbleWindow(size: FacecamSize) {
        val bubblePx = dp(size.dpSize)
        val borderPx = dp(3)

        val bubble = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#141722"))
                setStroke(borderPx, currentRingColor)
            }
            setPadding(borderPx, borderPx, borderPx, borderPx)
            elevation = dp(10).toFloat()
            visibility = if (facecamVisible && hasCameraPermission) View.VISIBLE else View.GONE
        }

        val ovalClipper = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }

        val camPreview = PreviewView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            outlineProvider = ovalClipper
            clipToOutline = true
            visibility = if (currentBackground == WebcamBackground.DEFAULT) View.VISIBLE else View.GONE
        }
        bubble.addView(camPreview)

        val segView = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = ovalClipper
            clipToOutline = true
            visibility = if (currentBackground != WebcamBackground.DEFAULT) View.VISIBLE else View.GONE
            currentBackground.drawableRes?.let { setImageResource(it) }
        }
        bubble.addView(segView)

        val params = WindowManager.LayoutParams(
            bubblePx,
            bubblePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(20)
            y = dp(180)
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        var lastTapMs = 0L

        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        isDragging = true
                    }
                    params.x = initialX + dx
                    params.y = initialY + dy
                    try {
                        windowManager.updateViewLayout(bubble, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        val now = SystemClock.elapsedRealtime()
                        if (isActivelyRecording) {
                            // Double-tap bubble during active recording pauses MediaRecorder FIRST
                            // before revealing Resume/Stop controls so controls never appear in the video.
                            if (now - lastTapMs <= 360L) {
                                lastTapMs = 0L
                                onDoubleTapBubbleToPause()
                            } else {
                                lastTapMs = now
                            }
                        } else if (hasCameraPermission && facecamVisible) {
                            // In Standby/Paused, single tap flips front/back lens
                            useFrontCamera = !useFrontCamera
                            bindCamera()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(bubble, params)
            bubbleRoot = bubble
            previewView = camPreview
            segmentedView = segView
            bubbleParams = params
            if (hasCameraPermission && facecamVisible) {
                startCamera()
            }
        } catch (e: Exception) {
            Log.w("FloatingFacecam", "Could not attach facecam bubble window: ${e.message}")
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showStandbyControlsPill() {
        hideControls()
        if (!Settings.canDrawOverlays(context)) return

        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#F0151822"))
                setStroke(dp(1), Color.parseColor("#4A5573"))
            }
            elevation = dp(12).toFloat()
        }

        val hintText = TextView(context).apply {
            text = "Navigate to any screen, then tap REC"
            setTextColor(Color.parseColor("#A6B0C6"))
            textSize = 11f
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        wrapper.addView(hintText)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Primary Start Recording Button
        val recBtn = TextView(context).apply {
            text = "● REC"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#FF4D3D"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { onStartCapture() }
        }
        row.addView(recBtn)

        // Facecam Toggle Button
        if (hasCameraPermission) {
            val camBtn = TextView(context).apply {
                text = if (facecamVisible) "CAM ON" else "CAM OFF"
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(
                        if (facecamVisible) Color.parseColor("#2A4185") else Color.parseColor("#2A3144")
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    facecamVisible = !facecamVisible
                    text = if (facecamVisible) "CAM ON" else "CAM OFF"
                    (background as? GradientDrawable)?.setColor(
                        if (facecamVisible) Color.parseColor("#2A4185") else Color.parseColor("#2A3144")
                    )
                    updateBubbleVisibility()
                    onToggleFacecam(facecamVisible)
                }
            }
            row.addView(camBtn)

            // Quick Virtual Background Cycle Button (hidden once recording starts)
            val bgBtn = TextView(context).apply {
                text = "BG: ${currentBackground.shortLabel}"
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(11), dp(8), dp(11), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(
                        if (currentBackground == WebcamBackground.DEFAULT) {
                            Color.parseColor("#2A3144")
                        } else {
                            Color.parseColor("#1D5C4E")
                        }
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    val prevWasDefault = currentBackground == WebcamBackground.DEFAULT
                    currentBackground = currentBackground.next()
                    val nowIsDefault = currentBackground == WebcamBackground.DEFAULT
                    text = "BG: ${currentBackground.shortLabel}"
                    (background as? GradientDrawable)?.setColor(
                        if (nowIsDefault) Color.parseColor("#2A3144") else Color.parseColor("#1D5C4E")
                    )
                    if (!nowIsDefault) {
                        currentBackground.drawableRes?.let { res ->
                            segmentedView?.setImageResource(res)
                        }
                    }
                    if (prevWasDefault != nowIsDefault) {
                        previewView?.visibility = if (nowIsDefault) View.VISIBLE else View.GONE
                        segmentedView?.visibility = if (nowIsDefault) View.GONE else View.VISIBLE
                        if (facecamVisible) {
                            bindCamera()
                        }
                    }
                }
            }
            row.addView(bgBtn)
        }

        // Cancel Standby Button
        val closeBtn = TextView(context).apply {
            text = "✕"
            setTextColor(Color.parseColor("#D0D7E8"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2A3144"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { onCancelStandby() }
        }
        row.addView(closeBtn)

        wrapper.addView(row)
        attachControlsWindow(wrapper, initialX = dp(24), initialY = dp(80))
    }

    /**
     * Displays a clean floating countdown badge on the user's chosen screen BEFORE capture begins.
     * This window is completely removed before MediaRecorder starts.
     */
    fun showCountdown(secondsRemaining: Int) {
        if (!Settings.canDrawOverlays(context)) return
        val existingLabel = countdownLabel
        if (controlsRoot != null && existingLabel != null) {
            existingLabel.post { existingLabel.text = "$secondsRemaining" }
            return
        }
        hideControls()

        val badge = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.parseColor("#F0151822"))
                setStroke(dp(2), Color.parseColor("#FF4D3D"))
            }
            elevation = dp(14).toFloat()
        }

        val numText = TextView(context).apply {
            text = "$secondsRemaining"
            setTextColor(Color.parseColor("#FF4D3D"))
            textSize = 28f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, dp(12), 0)
        }
        countdownLabel = numText
        badge.addView(numText)

        val infoText = TextView(context).apply {
            text = "Starting…"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, 0, dp(12), 0)
        }
        badge.addView(infoText)

        val cancelBtn = TextView(context).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2A3144"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { onCancelCountdown() }
        }
        badge.addView(cancelBtn)

        attachControlsWindow(badge, initialX = dp(48), initialY = dp(90))
    }

    /**
     * Marks recording as actively capturing and COMPLETELY removes the controls pill window.
     * Only the clean circular facecam bubble remains on screen to be captured in the video.
     */
    fun enterActiveRecordingMode() {
        isActivelyRecording = true
        hideControls()
    }

    /**
     * Called ONLY AFTER MediaRecorder.pause() has frozen capture, so showing Resume/Mute/Stop
     * controls never enters a single frame of the saved video recording.
     */
    fun showPausedControls(elapsedMs: Long, micMuted: Boolean) {
        isActivelyRecording = false
        hideControls()
        if (!Settings.canDrawOverlays(context)) return

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(Color.parseColor("#F2151822"))
                setStroke(dp(1), Color.parseColor("#FFB020"))
            }
            elevation = dp(12).toFloat()
        }

        val pausedBadge = TextView(context).apply {
            text = "PAUSED ${formatDuration(elapsedMs)}"
            setTextColor(Color.parseColor("#FFB020"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(4), 0, dp(10), 0)
        }
        pausedTimerLabel = pausedBadge
        pill.addView(pausedBadge)

        // Resume button (removes pill FIRST, then calls MediaRecorder.resume)
        val resumeBtn = TextView(context).apply {
            text = "▶"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2CE59B"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { onResumeCapture() }
        }
        pill.addView(resumeBtn)

        // Mic mute toggle (if audio enabled)
        if (currentAudioMode != AudioCaptureMode.MUTED) {
            val micBtn = TextView(context).apply {
                text = if (micMuted) "MUTE" else "MIC"
                setTextColor(Color.WHITE)
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (micMuted) Color.parseColor("#C82829") else Color.parseColor("#2A3144"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(34)).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener { onToggleMic() }
            }
            pausedMicBtn = micBtn
            pill.addView(micBtn)
        }

        // Stop & Save button
        val stopBtn = TextView(context).apply {
            text = "■"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF4D3D"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { onStopCapture() }
        }
        pill.addView(stopBtn)

        attachControlsWindow(pill, initialX = dp(24), initialY = dp(84))
    }

    fun updatePausedMicState(micMuted: Boolean) {
        pausedMicBtn?.post {
            pausedMicBtn?.text = if (micMuted) "MUTE" else "MIC"
            (pausedMicBtn?.background as? GradientDrawable)?.setColor(
                if (micMuted) Color.parseColor("#C82829") else Color.parseColor("#2A3144")
            )
        }
    }

    /**
     * Immediately removes ONLY the floating controls window from WindowManager.
     */
    fun hideControls() {
        controlsRoot?.let { view ->
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Exception) {
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                }
            }
        }
        controlsRoot = null
        controlsParams = null
        countdownLabel = null
        pausedTimerLabel = null
        pausedMicBtn = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachControlsWindow(view: View, initialX: Int, initialY: Int) {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - touchX).toInt()
                    params.y = startY + (event.rawY - touchY).toInt()
                    try {
                        windowManager.updateViewLayout(view, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(view, params)
            controlsRoot = view
            controlsParams = params
        } catch (e: Exception) {
            Log.w("FloatingFacecam", "Could not attach controls pill window: ${e.message}")
        }
    }

    private fun updateBubbleVisibility() {
        val bubble = bubbleRoot ?: return
        if (facecamVisible && hasCameraPermission) {
            bubble.visibility = View.VISIBLE
            if (cameraProvider == null) {
                startCamera()
            } else {
                bindCamera()
            }
        } else {
            bubble.visibility = View.GONE
            try {
                cameraProvider?.unbindAll()
            } catch (_: Exception) {
            }
        }
    }

    private fun startCamera() {
        if (lifecycleOwner == null) {
            lifecycleOwner = OverlayLifecycleOwner().also { it.start() }
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                cameraProvider = future.get()
                if (facecamVisible) {
                    bindCamera()
                }
            } catch (e: Exception) {
                Log.w("FloatingFacecam", "CameraX provider failed: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bindCamera() {
        val provider = cameraProvider ?: return
        val owner = lifecycleOwner ?: return
        val previewSurface = previewView ?: return
        val segOutput = segmentedView

        try {
            provider.unbindAll()
            val selector = if (useFrontCamera && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            if (currentBackground == WebcamBackground.DEFAULT || segOutput == null) {
                previewSurface.visibility = View.VISIBLE
                segOutput?.visibility = View.GONE
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewSurface.surfaceProvider
                }
                provider.bindToLifecycle(owner, selector, preview)
            } else {
                previewSurface.visibility = View.GONE
                segOutput.visibility = View.VISIBLE

                val engine = backgroundEngine ?: FacecamBackgroundEngine(context).also {
                    backgroundEngine = it
                }
                val executor = analysisExecutor ?: Executors.newSingleThreadExecutor().also {
                    analysisExecutor = it
                }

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

                val mirrorFront = useFrontCamera
                analysis.setAnalyzer(executor) { imageProxy ->
                    try {
                        val activeBg = currentBackground
                        val composited = engine.processFrame(
                            imageProxy = imageProxy,
                            mirrorHorizontally = mirrorFront,
                            background = activeBg
                        )
                        if (composited != null) {
                            segOutput.post {
                                if (segmentedView != null && currentBackground != WebcamBackground.DEFAULT) {
                                    segOutput.setImageBitmap(composited)
                                }
                            }
                        }
                    } finally {
                        imageProxy.close()
                    }
                }

                provider.bindToLifecycle(owner, selector, analysis)
            }
        } catch (e: Exception) {
            Log.w("FloatingFacecam", "Failed to bind overlay camera: ${e.message}")
        }
    }

    fun dismiss() {
        isActivelyRecording = false
        hideControls()
        try {
            cameraProvider?.unbindAll()
        } catch (_: Exception) {
        }
        cameraProvider = null
        try {
            analysisExecutor?.shutdownNow()
        } catch (_: Exception) {
        }
        analysisExecutor = null
        try {
            backgroundEngine?.close()
        } catch (_: Exception) {
        }
        backgroundEngine = null
        try {
            lifecycleOwner?.destroy()
        } catch (_: Exception) {
        }
        lifecycleOwner = null
        bubbleRoot?.let { view ->
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Exception) {
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                }
            }
        }
        bubbleRoot = null
        previewView = null
        segmentedView = null
        bubbleParams = null
    }
}
