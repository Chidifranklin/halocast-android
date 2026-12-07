package com.example.data

import androidx.annotation.DrawableRes
import androidx.annotation.Keep
import com.example.R
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class CaptureResolution(val label: String, val shortEdgePx: Int) {
    HD_720P("720p HD", 720),
    FHD_1080P("1080p FHD", 1080),
    NATIVE("Native", 0);

    companion object {
        fun fromRaw(raw: String?): CaptureResolution =
            entries.firstOrNull { it.name == raw } ?: FHD_1080P
    }
}

enum class AudioCaptureMode(val label: String, val subtitle: String) {
    STUDIO_MIC("Studio Mic", "Full-range narration"),
    VOICE_ISOLATION("Voice Focus", "Noise-reduced speech"),
    MUTED("No Audio", "Silent screen capture");

    companion object {
        fun fromRaw(raw: String?): AudioCaptureMode =
            entries.firstOrNull { it.name == raw } ?: STUDIO_MIC
    }
}

enum class FacecamSize(val label: String, val dpSize: Int) {
    SMALL("S", 96),
    MEDIUM("M", 124),
    LARGE("L", 156);

    companion object {
        fun fromRaw(raw: String?): FacecamSize =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

enum class FacecamRingStyle(val label: String, val colorArgb: Int) {
    VERMILION("Vermilion", 0xFFFF4D3D.toInt()),
    COBALT("Cobalt", 0xFF4D7CFE.toInt()),
    MINT("Mint", 0xFF2CE59B.toInt()),
    PURE("White", 0xFFFFFFFF.toInt());

    companion object {
        fun fromRaw(raw: String?): FacecamRingStyle =
            entries.firstOrNull { it.name == raw } ?: VERMILION
    }
}

enum class WebcamBackground(
    val label: String,
    val shortLabel: String,
    val category: String,
    @DrawableRes val drawableRes: Int?
) {
    DEFAULT("Default Camera", "Default", "Original", null),
    SOFT_BLUR("Soft Bokeh Blur", "Soft Blur", "Blur", null),
    TECH_BRO_STUDIO("Tech Bro Studio", "Tech Studio", "Creator", R.drawable.img_bg_tech_studio),
    MODERN_OFFICE("Executive Office", "Office", "Office", R.drawable.img_bg_modern_office),
    SCANDI_INTERIOR("Sunlit Scandi Loft", "Sunlit Loft", "Interior", R.drawable.img_bg_scandi_interior),
    DESIGNER_STUDY("Designer Library", "Study", "Interior", R.drawable.img_bg_designer_study),
    ATELIER_LOFT("Atelier Archway", "Atelier", "Interior", R.drawable.img_bg_atelier_loft);

    fun next(): WebcamBackground {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromRaw(raw: String?): WebcamBackground =
            entries.firstOrNull { it.name == raw } ?: DEFAULT
    }
}

enum class StorageDestination(val label: String, val subtitle: String) {
    LOCAL("Device Only", "Save MP4 to Movies/HaloCast"),
    CLOUD("Device + Cloud", "Sync & create shareable link");

    companion object {
        fun fromRaw(raw: String?): StorageDestination =
            entries.firstOrNull { it.name == raw } ?: CLOUD
    }
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    CLOUD("Cloud"),
    LOCAL("Local"),
    SHARED("Shared")
}

data class RecordingConfig(
    val resolution: CaptureResolution = CaptureResolution.FHD_1080P,
    val fps: Int = 30,
    val bitrateMbps: Int = 12,
    val audioMode: AudioCaptureMode = AudioCaptureMode.STUDIO_MIC,
    val facecamEnabled: Boolean = true,
    val useFrontCamera: Boolean = true,
    val facecamSize: FacecamSize = FacecamSize.MEDIUM,
    val facecamRingStyle: FacecamRingStyle = FacecamRingStyle.VERMILION,
    val webcamBackground: WebcamBackground = WebcamBackground.DEFAULT,
    val countdownSec: Int = 3,
    val destination: StorageDestination = StorageDestination.CLOUD
)

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "Creator",
    val email: String? = null,
    val photoUrl: String? = null,
    val defaultResolution: String = CaptureResolution.FHD_1080P.name,
    val defaultFps: Int = 30,
    val defaultBitrateMbps: Int = 12,
    val defaultAudioMode: String = AudioCaptureMode.STUDIO_MIC.name,
    val defaultFacecamEnabled: Boolean = true,
    val defaultFacecamSize: String = FacecamSize.MEDIUM.name,
    val defaultCountdownSec: Int = 3,
    val defaultDestination: String = StorageDestination.CLOUD.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RecordingItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "Screen Recording",
    val notes: String? = null,
    val durationMs: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val width: Int = 1080,
    val height: Int = 1920,
    val fps: Int = 30,
    val audioMode: String = AudioCaptureMode.STUDIO_MIC.name,
    val facecamEnabled: Boolean = true,
    val storageMode: String = StorageDestination.LOCAL.name,
    val cloudSynced: Boolean = false,
    val cloudVideoStored: Boolean = false,
    val chunkCount: Int = 0,
    val localUri: String? = null,
    val thumbnailBase64: String? = null,
    val shareEnabled: Boolean = false,
    val shareId: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun shareLink(): String? = shareId?.takeIf { it.isNotBlank() }?.let { "https://halocast.app/share/$it" }
}

@Keep
@IgnoreExtraProperties
data class SharedRecordingItem(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val ownerName: String = "Creator",
    val recordingId: String = "",
    val title: String = "Shared Cast",
    val notes: String? = null,
    val durationMs: Long = 0L,
    val width: Int = 1080,
    val height: Int = 1920,
    val fps: Int = 30,
    val audioMode: String = AudioCaptureMode.STUDIO_MIC.name,
    val facecamEnabled: Boolean = true,
    val cloudVideoStored: Boolean = false,
    val chunkCount: Int = 0,
    val thumbnailBase64: String? = null,
    val viewCount: Int = 0,
    val active: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

fun formatDuration(durationMs: Long): String {
    val totalSec = (durationMs.coerceAtLeast(0L) / 1000L)
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1.0 -> "%.1f MB".format(mb)
        else -> "%.0f KB".format(kb.coerceAtLeast(1.0))
    }
}
