package com.swipewipe.core.model

data class StorageSnapshot(
    val totalDeviceBytes: Long,
    val availableDeviceBytes: Long,
    val photoBytes: Long,
    val videoBytes: Long,
    val recycleBinBytes: Long,
    val markedForRecoveryBytes: Long,
    val reclaimedAllTimeBytes: Long,
    val albumDistribution: List<AlbumStorage>,
    val largestMedia: List<MediaItem>,
    val history: List<CleaningHistory>,
)

data class AlbumStorage(
    val bucketKey: String,
    val name: String,
    val bytes: Long,
    val itemCount: Int,
)
