package com.swipewipe.domain.repository

import androidx.paging.PagingData
import com.swipewipe.core.model.Album
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaOperationResult
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSyncState
import com.swipewipe.core.model.MediaType
import kotlinx.coroutines.flow.Flow

interface MediaRepository {
    val syncState: Flow<MediaSyncState>
    fun observeMedia(query: MediaQuery): Flow<PagingData<MediaItem>>
    fun observeAlbums(): Flow<List<Album>>
    fun observeMedia(key: String): Flow<MediaItem?>
    suspend fun synchronize(forceFull: Boolean = false)
    suspend fun media(query: MediaQuery, limit: Int? = null, offset: Int = 0): List<MediaItem>
    suspend fun media(key: String): MediaItem?
    suspend fun mediaByKeys(keys: List<String>): List<MediaItem>
    suspend fun rename(item: MediaItem, newDisplayName: String): MediaOperationResult
    suspend fun setFavorite(item: MediaItem, favorite: Boolean): MediaOperationResult
    suspend fun copyTo(item: MediaItem, destinationRelativePath: String): MediaOperationResult
    suspend fun moveTo(item: MediaItem, destinationRelativePath: String): MediaOperationResult
    suspend fun deleteDirect(item: MediaItem): MediaOperationResult
    fun inferType(mimeType: String): MediaType?
}
