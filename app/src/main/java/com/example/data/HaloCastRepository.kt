package com.example.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class HaloCastRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        const val MAX_CLOUD_VIDEO_BYTES = 12L * 1024L * 1024L // 12 MB max chunked cloud storage
        const val RAW_CHUNK_SIZE_BYTES = 420 * 1024 // ~560 KB base64 (< 750 KB rule cap & 1 MB doc cap)
        const val MAX_CHUNKS = 30
    }

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        }
        return uid
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "").take(64).ifBlank {
            "hc_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserProfile(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val path = "users/$uid"
        return try {
            val currentUid = requireUserId()
            check(currentUid == uid) { "Signed-in user mismatch" }
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val safeName = (user.displayName ?: user.email?.substringBefore("@") ?: "Creator")
                    .trim()
                    .take(80)
                    .ifBlank { "Creator" }
                val payload = buildMap<String, Any> {
                    put("userId", uid)
                    put("displayName", safeName)
                    user.email?.trim()?.take(120)?.takeIf { it.isNotEmpty() }?.let { put("email", it) }
                    user.photoUrl?.toString()?.take(500)?.takeIf { it.isNotEmpty() }?.let { put("photoUrl", it) }
                    put("defaultResolution", CaptureResolution.FHD_1080P.name)
                    put("defaultFps", 30)
                    put("defaultBitrateMbps", 12)
                    put("defaultAudioMode", AudioCaptureMode.STUDIO_MIC.name)
                    put("defaultFacecamEnabled", true)
                    put("defaultFacecamSize", FacecamSize.MEDIUM.name)
                    put("defaultCountdownSec", 3)
                    put("defaultDestination", StorageDestination.CLOUD.name)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePreferences(userId: String, config: RecordingConfig): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val safeFps = if (config.fps == 60) 60 else 30
            val safeBitrate = if (config.bitrateMbps in listOf(8, 12, 20)) config.bitrateMbps else 12
            val safeCountdown = if (config.countdownSec in listOf(0, 3, 5)) config.countdownSec else 3
            db.collection("users").document(uid)
                .update(
                    mapOf(
                        "defaultResolution" to config.resolution.name,
                        "defaultFps" to safeFps,
                        "defaultBitrateMbps" to safeBitrate,
                        "defaultAudioMode" to config.audioMode.name,
                        "defaultFacecamEnabled" to config.facecamEnabled,
                        "defaultFacecamSize" to config.facecamSize.name,
                        "defaultCountdownSec" to safeCountdown,
                        "defaultDestination" to config.destination.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    fun observeRecordings(userId: String): Flow<List<RecordingItem>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/recordings"
        emitAll(
            db.collection("users").document(userId).collection("recordings")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        RecordingItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createRecording(
        userId: String,
        title: String,
        durationMs: Long,
        fileSizeBytes: Long,
        width: Int,
        height: Int,
        fps: Int,
        audioMode: AudioCaptureMode,
        facecamEnabled: Boolean,
        storageMode: StorageDestination,
        localUri: String?,
        thumbnailBase64: String?
    ): Result<String> {
        var path = "users/$userId/recordings"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val docRef = db.collection("users").document(uid).collection("recordings").document()
            path = docRef.path

            val safeTitle = title.trim().take(120).ifBlank { "Screen Recording" }
            val payload = buildMap<String, Any> {
                put("userId", uid)
                put("title", safeTitle)
                put("durationMs", durationMs.coerceIn(0L, 86_400_000L))
                put("fileSizeBytes", fileSizeBytes.coerceIn(0L, 10_737_418_240L))
                put("width", width.coerceIn(1, 4320))
                put("height", height.coerceIn(1, 4320))
                put("fps", fps.coerceIn(1, 120))
                put("audioMode", audioMode.name)
                put("facecamEnabled", facecamEnabled)
                put("storageMode", storageMode.name)
                put("cloudSynced", storageMode == StorageDestination.CLOUD)
                put("cloudVideoStored", false)
                put("chunkCount", 0)
                localUri?.take(500)?.takeIf { it.isNotBlank() }?.let { put("localUri", it) }
                thumbnailBase64?.take(145_000)?.takeIf { it.isNotBlank() }?.let { put("thumbnailBase64", it) }
                put("shareEnabled", false)
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun uploadRecordingToCloud(
        context: Context,
        userId: String,
        recording: RecordingItem,
        onProgress: (Float) -> Unit
    ): Result<Boolean> {
        val recordingPath = "users/$userId/recordings/${recording.id}"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            require(recording.id.isNotBlank()) { "Recording ID must not be blank" }

            val uriString = recording.localUri
            if (uriString.isNullOrBlank()) {
                return Result.failure(IllegalStateException("Local video file URI not found on this device."))
            }

            val bytes = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(Uri.parse(uriString))?.use { input ->
                    val maxRead = (MAX_CLOUD_VIDEO_BYTES + 1).toInt()
                    val buffer = ByteArray(16 * 1024)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > maxRead) {
                            return@use null
                        }
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
            }

            if (bytes == null) {
                // Larger than 12 MB: sync metadata & thumbnail only
                db.collection("users").document(uid).collection("recordings").document(recording.id)
                    .update(
                        mapOf(
                            "storageMode" to StorageDestination.CLOUD.name,
                            "cloudSynced" to true,
                            "cloudVideoStored" to false,
                            "chunkCount" to 0,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                onProgress(1f)
                return Result.success(false)
            }

            if (bytes.isEmpty()) {
                return Result.failure(IllegalStateException("Video file is empty."))
            }

            val chunks = mutableListOf<String>()
            var offset = 0
            while (offset < bytes.size && chunks.size < MAX_CHUNKS) {
                val end = (offset + RAW_CHUNK_SIZE_BYTES).coerceAtMost(bytes.size)
                val slice = bytes.copyOfRange(offset, end)
                val encoded = Base64.encodeToString(slice, Base64.NO_WRAP)
                if (encoded.length > 740_000) {
                    return Result.failure(IllegalStateException("Video chunk exceeds maximum size."))
                }
                chunks.add(encoded)
                offset = end
            }

            val chunksRef = db.collection("users").document(uid)
                .collection("recordings").document(recording.id)
                .collection("chunks")

            chunks.forEachIndexed { index, dataBase64 ->
                val chunkDoc = chunksRef.document("chunk_$index")
                chunkDoc.set(
                    mapOf(
                        "userId" to uid,
                        "chunkIndex" to index,
                        "dataBase64" to dataBase64,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                onProgress((index + 1).toFloat() / chunks.size.toFloat())
            }

            db.collection("users").document(uid).collection("recordings").document(recording.id)
                .update(
                    mapOf(
                        "storageMode" to StorageDestination.CLOUD.name,
                        "cloudSynced" to true,
                        "cloudVideoStored" to true,
                        "chunkCount" to chunks.size,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()

            // If already shared, mirror chunks to shared_recordings too
            val activeShareId = recording.shareId
            if (recording.shareEnabled && !activeShareId.isNullOrBlank()) {
                val sharedChunksRef = db.collection("shared_recordings")
                    .document(activeShareId)
                    .collection("chunks")
                chunks.forEachIndexed { index, dataBase64 ->
                    sharedChunksRef.document("chunk_$index").set(
                        mapOf(
                            "ownerId" to uid,
                            "chunkIndex" to index,
                            "dataBase64" to dataBase64,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
                db.collection("shared_recordings").document(activeShareId)
                    .update(
                        mapOf(
                            "cloudVideoStored" to true,
                            "chunkCount" to chunks.size,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            }

            Result.success(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, recordingPath)
            Result.failure(e)
        }
    }

    suspend fun downloadUserCloudVideoToCache(
        context: Context,
        userId: String,
        recordingId: String,
        chunkCount: Int,
        onProgress: (Float) -> Unit
    ): Result<File> {
        val basePath = "users/$userId/recordings/$recordingId/chunks"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            require(chunkCount in 1..MAX_CHUNKS) { "No cloud chunks stored for this recording." }

            val cacheDir = File(context.cacheDir, "cloud_videos").apply { mkdirs() }
            val outFile = File(cacheDir, "user_${sanitizeId(recordingId)}.mp4")

            val chunksRef = db.collection("users").document(uid)
                .collection("recordings").document(recordingId)
                .collection("chunks")

            withContext(Dispatchers.IO) {
                FileOutputStream(outFile).use { fos ->
                    for (i in 0 until chunkCount) {
                        val snap = chunksRef.document("chunk_$i").get().await()
                        val b64 = snap.getString("dataBase64")
                            ?: throw IllegalStateException("Missing cloud chunk $i")
                        val decoded = Base64.decode(b64, Base64.DEFAULT)
                        fos.write(decoded)
                        onProgress((i + 1).toFloat() / chunkCount.toFloat())
                    }
                    fos.flush()
                }
            }
            Result.success(outFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, basePath)
            Result.failure(e)
        }
    }

    suspend fun downloadSharedVideoToCache(
        context: Context,
        shareId: String,
        chunkCount: Int,
        onProgress: (Float) -> Unit
    ): Result<File> {
        val basePath = "shared_recordings/$shareId/chunks"
        return try {
            requireUserId()
            val cleanShareId = sanitizeId(shareId)
            require(chunkCount in 1..MAX_CHUNKS) { "No cloud video stream stored for this shared cast." }

            val cacheDir = File(context.cacheDir, "cloud_videos").apply { mkdirs() }
            val outFile = File(cacheDir, "shared_${cleanShareId}.mp4")

            val chunksRef = db.collection("shared_recordings")
                .document(cleanShareId)
                .collection("chunks")

            withContext(Dispatchers.IO) {
                FileOutputStream(outFile).use { fos ->
                    for (i in 0 until chunkCount) {
                        val snap = chunksRef.document("chunk_$i").get().await()
                        val b64 = snap.getString("dataBase64")
                            ?: throw IllegalStateException("Missing shared video chunk $i")
                        val decoded = Base64.decode(b64, Base64.DEFAULT)
                        fos.write(decoded)
                        onProgress((i + 1).toFloat() / chunkCount.toFloat())
                    }
                    fos.flush()
                }
            }
            Result.success(outFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, basePath)
            Result.failure(e)
        }
    }

    suspend fun updateRecordingDetails(
        userId: String,
        recording: RecordingItem,
        newTitle: String,
        newNotes: String
    ): Result<Unit> {
        val path = "users/$userId/recordings/${recording.id}"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val safeTitle = newTitle.trim().take(120)
            require(safeTitle.isNotEmpty()) { "Title cannot be empty." }
            val safeNotes = newNotes.trim().take(1000)

            db.collection("users").document(uid)
                .collection("recordings").document(recording.id)
                .update(
                    mapOf(
                        "title" to safeTitle,
                        "notes" to safeNotes,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()

            val activeShareId = recording.shareId
            if (!activeShareId.isNullOrBlank()) {
                val sharedRef = db.collection("shared_recordings").document(activeShareId)
                val sharedSnap = sharedRef.get().await()
                if (sharedSnap.exists()) {
                    sharedRef.update(
                        mapOf(
                            "title" to safeTitle,
                            "notes" to safeNotes,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleShareLink(
        userId: String,
        ownerName: String,
        recording: RecordingItem,
        enable: Boolean,
        onProgress: (Float) -> Unit = {}
    ): Result<String?> {
        val recordingPath = "users/$userId/recordings/${recording.id}"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }

            val shareId = recording.shareId?.takeIf { it.isNotBlank() }
                ?: "hc-${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val sharedDocRef = db.collection("shared_recordings").document(shareId)
            val existingShared = sharedDocRef.get().await()

            if (enable) {
                val safeOwner = ownerName.trim().take(80).ifBlank { "Creator" }
                if (!existingShared.exists()) {
                    val payload = buildMap<String, Any> {
                        put("ownerId", uid)
                        put("ownerName", safeOwner)
                        put("recordingId", recording.id)
                        put("title", recording.title.trim().take(120).ifBlank { "Screen Recording" })
                        recording.notes?.trim()?.take(1000)?.takeIf { it.isNotEmpty() }?.let { put("notes", it) }
                        put("durationMs", recording.durationMs.coerceIn(0L, 86_400_000L))
                        put("width", recording.width.coerceIn(1, 4320))
                        put("height", recording.height.coerceIn(1, 4320))
                        put("fps", recording.fps.coerceIn(1, 120))
                        put("audioMode", AudioCaptureMode.fromRaw(recording.audioMode).name)
                        put("facecamEnabled", recording.facecamEnabled)
                        put("cloudVideoStored", recording.cloudVideoStored)
                        put("chunkCount", recording.chunkCount.coerceIn(0, MAX_CHUNKS))
                        recording.thumbnailBase64?.take(145_000)?.takeIf { it.isNotBlank() }?.let { put("thumbnailBase64", it) }
                        put("viewCount", 0)
                        put("active", true)
                        put("createdAt", FieldValue.serverTimestamp())
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    sharedDocRef.set(payload).await()
                } else {
                    sharedDocRef.update(
                        mapOf(
                            "ownerName" to safeOwner,
                            "title" to recording.title.trim().take(120).ifBlank { "Screen Recording" },
                            "cloudVideoStored" to recording.cloudVideoStored,
                            "chunkCount" to recording.chunkCount.coerceIn(0, MAX_CHUNKS),
                            "active" to true,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }

                // Mirror user's cloud chunks to shared_recordings/{shareId}/chunks so viewers can play
                if (recording.cloudVideoStored && recording.chunkCount > 0) {
                    val userChunksRef = db.collection("users").document(uid)
                        .collection("recordings").document(recording.id)
                        .collection("chunks")
                    val sharedChunksRef = sharedDocRef.collection("chunks")
                    for (i in 0 until recording.chunkCount) {
                        val existingSharedChunk = sharedChunksRef.document("chunk_$i").get().await()
                        if (!existingSharedChunk.exists()) {
                            val srcChunk = userChunksRef.document("chunk_$i").get().await()
                            val b64 = srcChunk.getString("dataBase64")
                            if (!b64.isNullOrBlank()) {
                                sharedChunksRef.document("chunk_$i").set(
                                    mapOf(
                                        "ownerId" to uid,
                                        "chunkIndex" to i,
                                        "dataBase64" to b64,
                                        "createdAt" to FieldValue.serverTimestamp()
                                    )
                                ).await()
                            }
                        }
                        onProgress((i + 1).toFloat() / recording.chunkCount.toFloat())
                    }
                }

                db.collection("users").document(uid)
                    .collection("recordings").document(recording.id)
                    .update(
                        mapOf(
                            "shareEnabled" to true,
                            "shareId" to shareId,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()

                Result.success(shareId)
            } else {
                if (existingShared.exists()) {
                    sharedDocRef.update(
                        mapOf(
                            "active" to false,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
                db.collection("users").document(uid)
                    .collection("recordings").document(recording.id)
                    .update(
                        mapOf(
                            "shareEnabled" to false,
                            "shareId" to shareId,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                Result.success(null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, recordingPath)
            Result.failure(e)
        }
    }

    suspend fun fetchSharedRecording(rawCodeOrUrl: String): Result<SharedRecordingItem> {
        val extracted = rawCodeOrUrl.trim()
            .substringAfterLast("/")
            .substringBefore("?")
            .trim()
        val path = "shared_recordings/$extracted"
        return try {
            requireUserId()
            require(extracted.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$"))) {
                "Enter a valid HaloCast share code or link."
            }
            val docRef = db.collection("shared_recordings").document(extracted)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalArgumentException("No shared recording found for code \"$extracted\"."))
            }
            val item = snap.toObject(
                SharedRecordingItem::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalStateException("Unable to read shared recording."))

            if (item.active) {
                try {
                    docRef.update(
                        mapOf(
                            "viewCount" to FieldValue.increment(1),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } catch (_: Exception) {
                    // View counter increment is best-effort
                }
            }
            Result.success(item.copy(viewCount = item.viewCount + 1))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun deleteRecording(
        context: Context,
        userId: String,
        recording: RecordingItem
    ): Result<Unit> {
        val path = "users/$userId/recordings/${recording.id}"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }

            // Delete user cloud chunks if any
            if (recording.chunkCount > 0) {
                val chunksRef = db.collection("users").document(uid)
                    .collection("recordings").document(recording.id)
                    .collection("chunks")
                for (i in 0 until recording.chunkCount) {
                    try {
                        chunksRef.document("chunk_$i").delete().await()
                    } catch (_: Exception) {
                    }
                }
            }

            // Delete shared recording & its chunks if present
            val activeShareId = recording.shareId
            if (!activeShareId.isNullOrBlank()) {
                val sharedRef = db.collection("shared_recordings").document(activeShareId)
                for (i in 0 until recording.chunkCount) {
                    try {
                        sharedRef.collection("chunks").document("chunk_$i").delete().await()
                    } catch (_: Exception) {
                    }
                }
                try {
                    sharedRef.delete().await()
                } catch (_: Exception) {
                }
            }

            // Delete recording metadata document
            db.collection("users").document(uid)
                .collection("recordings").document(recording.id)
                .delete().await()

            // Best-effort delete local MediaStore file
            recording.localUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.delete(Uri.parse(uriStr), null, null)
                    } catch (_: Exception) {
                    }
                }
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
