package com.example.recording

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.ImageProxy
import com.example.data.WebcamBackground
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Real-time virtual webcam background compositor using Google Play Services ML Kit Subject
 * Segmentation (unbundled — zero 4 KB legacy native binaries in the APK, ensuring 16 KB page-size
 * compatibility and clean installation across all Android devices).
 *
 * Shared by both the Studio circular preview and the floating facecam overlay bubble so the
 * speaker sees the exact same virtual studio, office, or interior background live and in
 * the final saved MP4 recording.
 */
class FacecamBackgroundEngine(context: Context) {

    private companion object {
        const val TAG = "FacecamBgEngine"
        // 320x320 square matches the circular bubble aspect ratio with crisp detail at smooth fps
        const val TARGET_SIZE = 320
        const val BLUR_DOWNSAMPLE_SIZE = 22
        const val MASK_LOW_THRESHOLD = 0.30f
        const val MASK_HIGH_THRESHOLD = 0.72f
    }

    private val appContext = context.applicationContext

    private val segmenter: SubjectSegmenter by lazy {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        SubjectSegmentation.getClient(options)
    }

    @Volatile
    private var isClosed = false

    private var cachedBackground: WebcamBackground? = null
    private var cachedBgPixels: IntArray? = null

    private val fgPixels = IntArray(TARGET_SIZE * TARGET_SIZE)
    private val blurBgPixels = IntArray(TARGET_SIZE * TARGET_SIZE)
    private val outPixels = IntArray(TARGET_SIZE * TARGET_SIZE)
    private val maskFloats = FloatArray(TARGET_SIZE * TARGET_SIZE)

    // Double-buffered output bitmaps so the UI thread can safely draw while the next frame renders
    private val outputBuffers = arrayOf(
        Bitmap.createBitmap(TARGET_SIZE, TARGET_SIZE, Bitmap.Config.ARGB_8888),
        Bitmap.createBitmap(TARGET_SIZE, TARGET_SIZE, Bitmap.Config.ARGB_8888)
    )
    private var bufferIndex = 0

    /**
     * Synchronously segments the foreground person from a CameraX RGBA ImageProxy on the analysis
     * executor and composites them cleanly over the selected [WebcamBackground].
     *
     * Caller MUST still close [imageProxy] (e.g., in a `finally` block).
     */
    fun processFrame(
        imageProxy: ImageProxy,
        mirrorHorizontally: Boolean,
        background: WebcamBackground
    ): Bitmap? {
        if (isClosed) return null

        val squareFrame = extractOrientedSquareBitmap(imageProxy, mirrorHorizontally) ?: return null
        if (background == WebcamBackground.DEFAULT) {
            return try {
                copyToDoubleBuffer(squareFrame)
            } finally {
                squareFrame.recycle()
            }
        }

        return try {
            val inputImage = InputImage.fromBitmap(squareFrame, 0)
            val result = Tasks.await(segmenter.process(inputImage), 450L, TimeUnit.MILLISECONDS)
            val confidenceMask = result.foregroundConfidenceMask
                ?: return copyToDoubleBuffer(squareFrame)

            confidenceMask.rewind()
            val expectedPixels = TARGET_SIZE * TARGET_SIZE
            if (confidenceMask.remaining() < expectedPixels) {
                return copyToDoubleBuffer(squareFrame)
            }
            confidenceMask.get(maskFloats, 0, expectedPixels)

            val bgPixels = resolveBackgroundPixels(background, squareFrame)
            squareFrame.getPixels(fgPixels, 0, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE)

            val invRange = 1f / (MASK_HIGH_THRESHOLD - MASK_LOW_THRESHOLD)
            for (i in 0 until expectedPixels) {
                outPixels[i] = blendPixel(fgPixels[i], bgPixels[i], maskFloats[i], invRange)
            }

            val dest = outputBuffers[bufferIndex]
            bufferIndex = 1 - bufferIndex
            dest.setPixels(outPixels, 0, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE)
            dest
        } catch (e: Exception) {
            Log.w(TAG, "Segmentation frame fallback: ${e.message}")
            copyToDoubleBuffer(squareFrame)
        } finally {
            squareFrame.recycle()
        }
    }

    private fun blendPixel(fg: Int, bg: Int, confidence: Float, invRange: Float): Int {
        if (confidence >= MASK_HIGH_THRESHOLD) return fg
        if (confidence <= MASK_LOW_THRESHOLD) return bg

        // Smoothstep feathering removes jagged edges around hair and shoulders
        val t = ((confidence - MASK_LOW_THRESHOLD) * invRange).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        val alpha = (smooth * 255f + 0.5f).toInt()
        val invAlpha = 255 - alpha

        val fgR = (fg shr 16) and 0xFF
        val fgG = (fg shr 8) and 0xFF
        val fgB = fg and 0xFF

        val bgR = (bg shr 16) and 0xFF
        val bgG = (bg shr 8) and 0xFF
        val bgB = bg and 0xFF

        val r = (fgR * alpha + bgR * invAlpha) shr 8
        val g = (fgG * alpha + bgG * invAlpha) shr 8
        val b = (fgB * alpha + bgB * invAlpha) shr 8

        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun resolveBackgroundPixels(
        background: WebcamBackground,
        liveSquareFrame: Bitmap
    ): IntArray {
        if (background == WebcamBackground.SOFT_BLUR) {
            val tiny = Bitmap.createScaledBitmap(
                liveSquareFrame,
                BLUR_DOWNSAMPLE_SIZE,
                BLUR_DOWNSAMPLE_SIZE,
                true
            )
            val blurred = Bitmap.createScaledBitmap(tiny, TARGET_SIZE, TARGET_SIZE, true)
            blurred.getPixels(blurBgPixels, 0, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE)
            tiny.recycle()
            blurred.recycle()
            return blurBgPixels
        }

        val existing = cachedBgPixels
        if (cachedBackground == background && existing != null) {
            return existing
        }

        val resId = background.drawableRes ?: return blurBgPixels
        val decoded = decodeCenterCroppedSquare(resId, TARGET_SIZE)
        val pixels = IntArray(TARGET_SIZE * TARGET_SIZE)
        if (decoded != null) {
            decoded.getPixels(pixels, 0, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE)
            decoded.recycle()
        } else {
            pixels.fill(0xFF141824.toInt())
        }
        cachedBackground = background
        cachedBgPixels = pixels
        return pixels
    }

    private fun decodeCenterCroppedSquare(resId: Int, targetSize: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(appContext.resources, resId, bounds)
            val minSide = min(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (minSide / (sample * 2) >= targetSize) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeResource(appContext.resources, resId, opts) ?: return null
            val side = min(raw.width, raw.height)
            val left = (raw.width - side) / 2
            val top = (raw.height - side) / 2
            val cropped = Bitmap.createBitmap(raw, left, top, side, side)
            if (cropped !== raw) raw.recycle()
            if (side != targetSize) {
                Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true).also {
                    if (it !== cropped) cropped.recycle()
                }
            } else {
                cropped
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode background drawable: ${e.message}")
            null
        }
    }

    private fun extractOrientedSquareBitmap(
        imageProxy: ImageProxy,
        mirrorHorizontally: Boolean
    ): Bitmap? {
        return try {
            val raw = imageProxy.toBitmap()
            val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()

            val matrix = Matrix().apply {
                if (rotation != 0f) {
                    postRotate(rotation)
                }
                if (mirrorHorizontally) {
                    postScale(-1f, 1f)
                }
            }

            val oriented = if (rotation != 0f || mirrorHorizontally) {
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else {
                raw
            }

            val side = min(oriented.width, oriented.height)
            val left = (oriented.width - side) / 2
            val top = (oriented.height - side) / 2
            val cropped = Bitmap.createBitmap(oriented, left, top, side, side)
            if (cropped !== oriented) oriented.recycle()

            if (side != TARGET_SIZE) {
                Bitmap.createScaledBitmap(cropped, TARGET_SIZE, TARGET_SIZE, true).also {
                    if (it !== cropped) cropped.recycle()
                }
            } else {
                cropped
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frame extraction failed: ${e.message}")
            null
        }
    }

    private fun copyToDoubleBuffer(source: Bitmap): Bitmap {
        source.getPixels(outPixels, 0, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE)
        val dest = outputBuffers[bufferIndex]
        bufferIndex = 1 - bufferIndex
        dest.setPixels(outPixels, 0, TARGET_SIZE, 0, 0, TARGET_SIZE, TARGET_SIZE)
        return dest
    }

    fun close() {
        isClosed = true
        try {
            segmenter.close()
        } catch (_: Exception) {
        }
    }
}
