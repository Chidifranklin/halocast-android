package com.example.recording

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VideoOutputHandle(
    val uri: Uri,
    val displayName: String,
    val parcelFileDescriptor: ParcelFileDescriptor,
    val legacyFile: File? = null
)

data class ExtractedVideoMetadata(
    val durationMs: Long,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val thumbnailBase64: String?
)

object MediaFileHelper {

    fun createVideoOutput(context: Context): VideoOutputHandle {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "HaloCast_$stamp.mp4"

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/HaloCast")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw IllegalStateException("Unable to create MediaStore video entry")

            val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Unable to open MediaStore file descriptor")

            VideoOutputHandle(
                uri = uri,
                displayName = fileName,
                parcelFileDescriptor = pfd
            )
        } else {
            val moviesDir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir,
                "HaloCast"
            ).apply { mkdirs() }
            val videoFile = File(moviesDir, fileName)
            val pfd = ParcelFileDescriptor.open(
                videoFile,
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
            )
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                videoFile
            )
            VideoOutputHandle(
                uri = contentUri,
                displayName = fileName,
                parcelFileDescriptor = pfd,
                legacyFile = videoFile
            )
        }
    }

    fun finalizeVideoOutput(context: Context, handle: VideoOutputHandle) {
        try {
            handle.parcelFileDescriptor.close()
        } catch (_: Exception) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                context.contentResolver.update(handle.uri, values, null, null)
            } catch (_: Exception) {
            }
        }
    }

    fun abortVideoOutput(context: Context, handle: VideoOutputHandle) {
        try {
            handle.parcelFileDescriptor.close()
        } catch (_: Exception) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.delete(handle.uri, null, null)
            } else {
                handle.legacyFile?.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun extractMetadata(
        context: Context,
        uri: Uri,
        fallbackDurationMs: Long,
        fallbackWidth: Int,
        fallbackHeight: Int
    ): ExtractedVideoMetadata {
        var duration = fallbackDurationMs
        var width = fallbackWidth
        var height = fallbackHeight
        var thumbBase64: String? = null
        var fileSize = 0L

        try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length >= 0L) fileSize = afd.length
            }
        } catch (_: Exception) {
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?.let { duration = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?.let { width = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?.let { height = it }

            val frame = retriever.getFrameAtTime(
                minOf(duration * 1000L / 3L, 1_500_000L),
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            ) ?: retriever.getFrameAtTime(0L)

            if (frame != null) {
                thumbBase64 = encodeThumbnail(frame)
                frame.recycle()
            }
        } catch (_: Exception) {
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }

        return ExtractedVideoMetadata(
            durationMs = duration.coerceAtLeast(0L),
            fileSizeBytes = fileSize.coerceAtLeast(0L),
            width = width.coerceAtLeast(1),
            height = height.coerceAtLeast(1),
            thumbnailBase64 = thumbBase64
        )
    }

    private fun encodeThumbnail(bitmap: Bitmap): String? {
        return try {
            val targetWidth = 360
            val scale = targetWidth.toFloat() / bitmap.width.coerceAtLeast(1).toFloat()
            val targetHeight = (bitmap.height * scale).toInt().coerceIn(120, 640)
            val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos)
            if (scaled !== bitmap) scaled.recycle()
            val encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            if (encoded.length <= 140_000) encoded else null
        } catch (_: Exception) {
            null
        }
    }

    fun isLocalUriReadable(context: Context, uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return try {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(uriString), "r")?.use {
                true
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun shareVideoUri(context: Context, uri: Uri, title: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share HaloCast Video"))
    }

    fun shareVideoFile(context: Context, file: File, title: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        shareVideoUri(context, uri, title)
    }

    fun shareTextLink(context: Context, title: String, link: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, "$title — Watch on HaloCast:\n$link")
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share HaloCast Link"))
    }
}
