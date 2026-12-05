package com.swipewipe.core.model

enum class ReviewDecision { KEEP, DELETE, FAVORITE, SKIP }
enum class ReviewOrder { CHRONOLOGICAL, REVERSE_CHRONOLOGICAL, RANDOM, LARGEST_FIRST }

data class ReviewFilter(
    val category: MediaCategory = MediaCategory.ALL,
    val type: MediaType? = null,
    val bucketKey: String? = null,
    val startDateSeconds: Long? = null,
    val endDateSeconds: Long? = null,
    val minimumSizeBytes: Long? = null,
    val unreviewedOnly: Boolean = true,
)

data class ReviewSessionConfig(
    val filter: ReviewFilter = ReviewFilter(),
    val order: ReviewOrder = ReviewOrder.REVERSE_CHRONOLOGICAL,
    val randomSeed: Long = System.currentTimeMillis(),
)

data class ReviewSession(
    val id: String,
    val config: ReviewSessionConfig,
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

data class ReviewProgress(
    val session: ReviewSession,
    val current: MediaItem?,
    val upcoming: List<MediaItem>,
    val remaining: Int,
    val canUndo: Boolean,
)

data class ReviewAction(
    val id: Long,
    val sessionId: String,
    val mediaKey: String,
    val decision: ReviewDecision,
    val previousFavorite: Boolean,
    val trashId: String?,
    val timestampMillis: Long,
)

data class ReviewSummary(
    val sessionId: String,
    val reviewed: Int,
    val keptPhotos: Int,
    val keptVideos: Int,
    val deletedPhotos: Int,
    val deletedVideos: Int,
    val favoritesAdded: Int,
    val markedBytes: Long,
    val actualReclaimedBytes: Long,
    val elapsedMillis: Long,
)

data class CleaningHistory(
    val id: Long,
    val completedAtMillis: Long,
    val reviewed: Int,
    val deleted: Int,
    val favorites: Int,
    val markedBytes: Long,
    val reclaimedBytes: Long,
    val elapsedMillis: Long,
)
