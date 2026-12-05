package com.swipewipe.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.model.ReviewOrder
import com.swipewipe.core.model.SmartCategory
import com.swipewipe.core.model.TrashState

@Entity(
    tableName = "media",
    indices = [
        Index("dateAddedSeconds"), Index("bucketKey"), Index("type"),
        Index("sizeBytes"), Index("isFavorite"), Index("displayName"),
    ],
)
data class MediaEntity(
    @PrimaryKey val key: String,
    val id: Long,
    val volumeName: String,
    val uri: String,
    val type: MediaType,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateAddedSeconds: Long,
    val dateModifiedSeconds: Long,
    val dateTakenMillis: Long?,
    val width: Int,
    val height: Int,
    val durationMs: Long?,
    val orientation: Int,
    val bucketId: Long,
    val bucketKey: String,
    val bucketName: String,
    val relativePath: String,
    val isFavorite: Boolean,
    val latitude: Double?,
    val longitude: Double?,
    val generation: Long,
)

data class MediaFingerprint(
    val key: String,
    val dateModifiedSeconds: Long,
    val sizeBytes: Long,
    val generation: Long,
)

data class AlbumRow(
    val bucketKey: String,
    val bucketId: Long,
    val volumeName: String,
    val bucketName: String,
    val relativePath: String,
    val itemCount: Int,
    val totalBytes: Long,
    val coverUri: String?,
    val lastModifiedSeconds: Long,
)

data class MediaStorageRow(
    val photoBytes: Long,
    val videoBytes: Long,
)

@Entity(tableName = "review_state")
data class ReviewStateEntity(
    @PrimaryKey val mediaKey: String,
    val decision: ReviewDecision,
    val reviewedAtMillis: Long,
    val sourceModifiedSeconds: Long,
    val sourceSizeBytes: Long,
    val sessionId: String,
)

@Entity(tableName = "review_session")
data class ReviewSessionEntity(
    @PrimaryKey val id: String,
    val category: MediaCategory,
    val type: MediaType?,
    val bucketKey: String?,
    val startDateSeconds: Long?,
    val endDateSeconds: Long?,
    val minimumSizeBytes: Long?,
    val unreviewedOnly: Boolean,
    val reviewOrder: ReviewOrder,
    val randomSeed: Long,
    val startedAtMillis: Long,
    val lastActiveAtMillis: Long,
    val completedAtMillis: Long?,
    val currentPosition: Int,
    val totalItems: Int,
    val reviewedCount: Int,
    val keptPhotos: Int,
    val keptVideos: Int,
    val deletedPhotos: Int,
    val deletedVideos: Int,
    val favoritesAdded: Int,
    val markedBytes: Long,
    val actualReclaimedBytes: Long,
)

@Entity(
    tableName = "review_queue",
    primaryKeys = ["sessionId", "position"],
    indices = [Index("mediaKey")],
)
data class ReviewQueueEntity(
    val sessionId: String,
    val position: Int,
    val mediaKey: String,
)

@Entity(tableName = "review_action", indices = [Index("sessionId"), Index("mediaKey")])
data class ReviewActionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val position: Int,
    val mediaKey: String,
    val decision: ReviewDecision,
    val mediaType: MediaType,
    val mediaSizeBytes: Long,
    val previousFavorite: Boolean,
    val trashId: String?,
    val timestampMillis: Long,
    val undone: Boolean = false,
    val previousReviewDecision: ReviewDecision? = null,
    val previousReviewedAtMillis: Long? = null,
    val previousSourceModifiedSeconds: Long? = null,
    val previousSourceSizeBytes: Long? = null,
    val previousReviewSessionId: String? = null,
)

@Entity(
    tableName = "trash",
    indices = [Index("state"), Index("expiresAtMillis"), Index("mediaKey"), Index("sessionId")],
)
data class TrashEntity(
    @PrimaryKey val id: String,
    val mediaKey: String,
    val sessionId: String?,
    val originalUri: String,
    val originalVolume: String,
    val originalMediaId: Long,
    val originalDisplayName: String,
    val originalRelativePath: String,
    val storedFilePath: String,
    val mimeType: String,
    val type: MediaType,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long?,
    val dateTakenMillis: Long?,
    @ColumnInfo(defaultValue = "0") val sourceModifiedSeconds: Long = 0L,
    @ColumnInfo(defaultValue = "0") val sourceIsFavorite: Boolean = false,
    val deletedAtMillis: Long,
    val expiresAtMillis: Long?,
    val sha256: String,
    val state: TrashState,
    val restoredUri: String? = null,
    @ColumnInfo(defaultValue = "") val lastError: String? = null,
)

@Entity(tableName = "media_analysis", indices = [Index("exactSha256"), Index("perceptualHash"), Index("burstGroup")])
data class AnalysisEntity(
    @PrimaryKey val mediaKey: String,
    val exactSha256: String?,
    val perceptualHash: Long?,
    val averageHash: Long?,
    val blurScore: Double?,
    val qualityScore: Double?,
    val burstGroup: String?,
    val analyzedAtMillis: Long,
    val sourceModifiedSeconds: Long,
)

@Entity(tableName = "cleaning_history")
data class CleaningHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val completedAtMillis: Long,
    val reviewed: Int,
    val deleted: Int,
    val favorites: Int,
    val markedBytes: Long,
    val reclaimedBytes: Long,
    val elapsedMillis: Long,
)

@Entity(tableName = "storage_event", indices = [Index("createdAtMillis"), Index("sessionId")])
data class StorageEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String?,
    val createdAtMillis: Long,
    val reclaimedBytes: Long,
    val itemCount: Int,
    val kind: Kind,
) {
    enum class Kind { PERMANENT_TRASH_DELETION, RESTORE }
}
