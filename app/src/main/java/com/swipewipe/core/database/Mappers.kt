package com.swipewipe.core.database

import android.net.Uri
import com.swipewipe.core.model.Album
import com.swipewipe.core.model.AnalysisProgress
import com.swipewipe.core.model.CleaningHistory
import com.swipewipe.core.model.MediaAnalysis
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.ReviewAction
import com.swipewipe.core.model.ReviewFilter
import com.swipewipe.core.model.ReviewSession
import com.swipewipe.core.model.ReviewSessionConfig
import com.swipewipe.core.model.TrashItem

fun MediaEntity.toDomain(): MediaItem = MediaItem(
    key = key, id = id, volumeName = volumeName, uri = Uri.parse(uri), type = type,
    displayName = displayName, mimeType = mimeType, sizeBytes = sizeBytes,
    dateAddedSeconds = dateAddedSeconds, dateModifiedSeconds = dateModifiedSeconds,
    dateTakenMillis = dateTakenMillis, width = width, height = height, durationMs = durationMs,
    orientation = orientation, bucketId = bucketId, bucketKey = bucketKey, bucketName = bucketName,
    relativePath = relativePath, isFavorite = isFavorite, latitude = latitude, longitude = longitude, generation = generation,
)

fun MediaItem.toEntity(): MediaEntity = MediaEntity(
    key = key, id = id, volumeName = volumeName, uri = uri.toString(), type = type,
    displayName = displayName, mimeType = mimeType, sizeBytes = sizeBytes,
    dateAddedSeconds = dateAddedSeconds, dateModifiedSeconds = dateModifiedSeconds,
    dateTakenMillis = dateTakenMillis, width = width, height = height, durationMs = durationMs,
    orientation = orientation, bucketId = bucketId, bucketKey = bucketKey, bucketName = bucketName,
    relativePath = relativePath, isFavorite = isFavorite, latitude = latitude, longitude = longitude, generation = generation,
)

fun AlbumRow.toDomain(excluded: Boolean, protected: Boolean): Album = Album(
    key = bucketKey, bucketId = bucketId, volumeName = volumeName, name = bucketName,
    relativePath = relativePath, itemCount = itemCount, totalBytes = totalBytes,
    coverUri = coverUri?.let(Uri::parse), lastModifiedSeconds = lastModifiedSeconds,
    excluded = excluded, protected = protected,
)

fun ReviewSessionEntity.toDomain(): ReviewSession = ReviewSession(
    id = id,
    config = ReviewSessionConfig(
        filter = ReviewFilter(
            category = category, type = type, bucketKey = bucketKey,
            startDateSeconds = startDateSeconds, endDateSeconds = endDateSeconds,
            minimumSizeBytes = minimumSizeBytes, unreviewedOnly = unreviewedOnly,
        ),
        order = reviewOrder, randomSeed = randomSeed,
    ),
    startedAtMillis = startedAtMillis, lastActiveAtMillis = lastActiveAtMillis,
    completedAtMillis = completedAtMillis, currentPosition = currentPosition,
    totalItems = totalItems, reviewedCount = reviewedCount,
    keptPhotos = keptPhotos, keptVideos = keptVideos,
    deletedPhotos = deletedPhotos, deletedVideos = deletedVideos,
    favoritesAdded = favoritesAdded, markedBytes = markedBytes,
    actualReclaimedBytes = actualReclaimedBytes,
)

fun ReviewSession.toEntity(): ReviewSessionEntity = ReviewSessionEntity(
    id = id, category = config.filter.category, type = config.filter.type,
    bucketKey = config.filter.bucketKey, startDateSeconds = config.filter.startDateSeconds,
    endDateSeconds = config.filter.endDateSeconds, minimumSizeBytes = config.filter.minimumSizeBytes,
    unreviewedOnly = config.filter.unreviewedOnly, reviewOrder = config.order,
    randomSeed = config.randomSeed, startedAtMillis = startedAtMillis,
    lastActiveAtMillis = lastActiveAtMillis, completedAtMillis = completedAtMillis,
    currentPosition = currentPosition, totalItems = totalItems, reviewedCount = reviewedCount,
    keptPhotos = keptPhotos, keptVideos = keptVideos,
    deletedPhotos = deletedPhotos, deletedVideos = deletedVideos,
    favoritesAdded = favoritesAdded, markedBytes = markedBytes,
    actualReclaimedBytes = actualReclaimedBytes,
)

fun ReviewActionEntity.toDomain(): ReviewAction = ReviewAction(
    id = id, sessionId = sessionId, mediaKey = mediaKey, decision = decision,
    previousFavorite = previousFavorite, trashId = trashId, timestampMillis = timestampMillis,
)

fun TrashEntity.toDomain(): TrashItem = TrashItem(
    id = id, mediaKey = mediaKey, sessionId = sessionId, originalUri = Uri.parse(originalUri),
    originalVolume = originalVolume, originalMediaId = originalMediaId,
    originalDisplayName = originalDisplayName, originalRelativePath = originalRelativePath,
    storedFilePath = storedFilePath, mimeType = mimeType, type = type, sizeBytes = sizeBytes,
    width = width, height = height, durationMs = durationMs, dateTakenMillis = dateTakenMillis,
    sourceModifiedSeconds = sourceModifiedSeconds, sourceIsFavorite = sourceIsFavorite,
    deletedAtMillis = deletedAtMillis, expiresAtMillis = expiresAtMillis, sha256 = sha256,
    state = state, restoredUri = restoredUri?.let(Uri::parse), lastError = lastError,
)

fun TrashItem.toEntity(): TrashEntity = TrashEntity(
    id = id, mediaKey = mediaKey, sessionId = sessionId, originalUri = originalUri.toString(),
    originalVolume = originalVolume, originalMediaId = originalMediaId,
    originalDisplayName = originalDisplayName, originalRelativePath = originalRelativePath,
    storedFilePath = storedFilePath, mimeType = mimeType, type = type, sizeBytes = sizeBytes,
    width = width, height = height, durationMs = durationMs, dateTakenMillis = dateTakenMillis,
    sourceModifiedSeconds = sourceModifiedSeconds, sourceIsFavorite = sourceIsFavorite,
    deletedAtMillis = deletedAtMillis, expiresAtMillis = expiresAtMillis, sha256 = sha256,
    state = state, restoredUri = restoredUri?.toString(), lastError = lastError,
)

fun AnalysisEntity.toDomain(): MediaAnalysis = MediaAnalysis(
    mediaKey = mediaKey, exactSha256 = exactSha256, perceptualHash = perceptualHash,
    averageHash = averageHash, blurScore = blurScore, qualityScore = qualityScore,
    burstGroup = burstGroup, analyzedAtMillis = analyzedAtMillis,
    sourceModifiedSeconds = sourceModifiedSeconds,
)

fun MediaAnalysis.toEntity(): AnalysisEntity = AnalysisEntity(
    mediaKey = mediaKey, exactSha256 = exactSha256, perceptualHash = perceptualHash,
    averageHash = averageHash, blurScore = blurScore, qualityScore = qualityScore,
    burstGroup = burstGroup, analyzedAtMillis = analyzedAtMillis,
    sourceModifiedSeconds = sourceModifiedSeconds,
)

fun CleaningHistoryEntity.toDomain(): CleaningHistory = CleaningHistory(
    id = id, completedAtMillis = completedAtMillis, reviewed = reviewed, deleted = deleted,
    favorites = favorites, markedBytes = markedBytes, reclaimedBytes = reclaimedBytes,
    elapsedMillis = elapsedMillis,
)
