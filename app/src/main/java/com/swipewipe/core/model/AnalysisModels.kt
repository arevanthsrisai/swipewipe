package com.swipewipe.core.model

enum class SmartCategory {
    EXACT_DUPLICATES, VISUALLY_SIMILAR, BURSTS, BLURRY, SCREENSHOTS,
    LARGE_VIDEOS, OLD_DOWNLOADS, OLD_SCREEN_RECORDINGS, LOW_QUALITY,
    UNREVIEWED, POTENTIALLY_UNNECESSARY,
}

data class MediaAnalysis(
    val mediaKey: String,
    val exactSha256: String?,
    val perceptualHash: Long?,
    val averageHash: Long?,
    val blurScore: Double?,
    val qualityScore: Double?,
    val burstGroup: String?,
    val analyzedAtMillis: Long,
    val sourceModifiedSeconds: Long,
)

data class DuplicateGroup(
    val id: String,
    val kind: SmartCategory,
    val items: List<MediaItem>,
    val recommendedKeepKey: String?,
    val reclaimableBytes: Long,
)

data class AnalysisProgress(
    val running: Boolean = false,
    val analyzed: Int = 0,
    val total: Int = 0,
    val error: String? = null,
)
