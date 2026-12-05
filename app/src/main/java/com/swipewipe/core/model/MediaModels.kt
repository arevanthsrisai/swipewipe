package com.swipewipe.core.model

import android.net.Uri

enum class MediaType { PHOTO, VIDEO }

enum class MediaCategory {
    ALL, CAMERA, SCREENSHOTS, DOWNLOADS, SCREEN_RECORDINGS, MESSAGING,
    FAVORITES, RECENT, LARGE_FILES, UNREVIEWED,
}

enum class MediaSort {
    DATE_NEWEST, DATE_OLDEST, NAME_ASCENDING, NAME_DESCENDING,
    SIZE_LARGEST, SIZE_SMALLEST, DURATION_LONGEST, MEDIA_TYPE,
}

data class MediaItem(
    val key: String,
    val id: Long,
    val volumeName: String,
    val uri: Uri,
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
) {
    val isVideo: Boolean get() = type == MediaType.VIDEO
    val resolutionLabel: String get() = if (width > 0 && height > 0) "$width × $height" else "Unknown"
    val originalPathLabel: String get() = "$volumeName/$relativePath$displayName"
}

data class Album(
    val key: String,
    val bucketId: Long,
    val volumeName: String,
    val name: String,
    val relativePath: String,
    val itemCount: Int,
    val totalBytes: Long,
    val coverUri: Uri?,
    val lastModifiedSeconds: Long,
    val excluded: Boolean = false,
    val protected: Boolean = false,
)

data class MediaQuery(
    val search: String = "",
    val category: MediaCategory = MediaCategory.ALL,
    val type: MediaType? = null,
    val bucketKey: String? = null,
    val startDateSeconds: Long? = null,
    val endDateSeconds: Long? = null,
    val minimumSizeBytes: Long? = null,
    val sort: MediaSort = MediaSort.DATE_NEWEST,
    val includeReviewed: Boolean = true,
)

data class MediaSyncState(
    val running: Boolean = false,
    val indexedItems: Int = 0,
    val lastSyncEpochMillis: Long? = null,
    val lastGeneration: Long? = null,
    val error: String? = null,
)

fun mediaKey(volumeName: String, id: Long): String = "$volumeName:$id"
