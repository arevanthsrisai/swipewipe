package com.swipewipe.data.storage

import android.os.Environment
import android.os.StatFs
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.database.toDomain
import com.swipewipe.core.model.AlbumStorage
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.model.StorageSnapshot
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.StorageRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest

@OptIn(ExperimentalCoroutinesApi::class)
class RoomStorageRepository(
    private val database: SwipeWipeDatabase,
    private val mediaRepository: MediaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : StorageRepository {
    override fun observeStorage(): Flow<StorageSnapshot> = combine(
        database.mediaDao().observeStorage(),
        database.trashDao().observeBinBytes(),
        database.storageDao().observeReclaimedBytes(),
        database.reviewDao().observeHistory(),
        database.mediaDao().observeAlbums(),
    ) { media, binBytes, reclaimed, history, albums ->
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        StorageSnapshot(
            totalDeviceBytes = stat.totalBytes,
            availableDeviceBytes = stat.availableBytes,
            photoBytes = media.photoBytes,
            videoBytes = media.videoBytes,
            recycleBinBytes = binBytes,
            markedForRecoveryBytes = binBytes,
            reclaimedAllTimeBytes = reclaimed.coerceAtLeast(0L),
            albumDistribution = albums.sortedByDescending { it.totalBytes }.take(10).map {
                AlbumStorage(it.bucketKey, it.bucketName, it.totalBytes, it.itemCount)
            },
            largestMedia = mediaRepository.media(MediaQuery(sort = MediaSort.SIZE_LARGEST), limit = 12),
            history = history.map { it.toDomain() },
        )
    }.flowOn(ioDispatcher)
}
