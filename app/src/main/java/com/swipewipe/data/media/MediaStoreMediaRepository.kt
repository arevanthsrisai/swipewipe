package com.swipewipe.data.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.swipewipe.core.database.MediaEntity
import com.swipewipe.core.database.MediaFingerprint
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.database.toDomain
import com.swipewipe.core.model.Album
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaOperationResult
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSyncState
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.mediaKey
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.SettingsRepository
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MediaStoreMediaRepository(
    private val context: Context,
    private val database: SwipeWipeDatabase,
    private val settingsRepository: SettingsRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : MediaRepository {
    private val resolver = context.contentResolver
    private val mediaDao = database.mediaDao()
    private val syncMutex = Mutex()
    private val metadata = context.getSharedPreferences("media_sync", Context.MODE_PRIVATE)
    private val observerScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val changeRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _syncState = MutableStateFlow(MediaSyncState())
    override val syncState = _syncState.asStateFlow()

    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) {
            changeRequests.tryEmit(Unit)
        }
    }

    init {
        resolver.registerContentObserver(filesUri, true, observer)
        observerScope.launch {
            changeRequests.debounce(700).collectLatest { synchronize() }
        }
    }

    override fun observeMedia(query: MediaQuery): Flow<PagingData<MediaItem>> =
        settingsRepository.settings.flatMapLatest { settings ->
            Pager(
                config = PagingConfig(pageSize = 60, prefetchDistance = 90, enablePlaceholders = false),
                pagingSourceFactory = { mediaDao.paging(MediaQueryBuilder.build(query, settings).toSupportSQLiteQuery()) },
            ).flow.map { paging -> paging.map { it.toDomain() } }
        }.flowOn(ioDispatcher)

    override fun observeAlbums(): Flow<List<Album>> =
        combine(mediaDao.observeAlbums(), settingsRepository.settings) { rows, settings ->
            rows.map { row ->
                row.toDomain(
                    excluded = row.bucketKey in settings.excludedAlbumKeys,
                    protected = row.bucketKey in settings.protectedAlbumKeys,
                )
            }
        }.flowOn(ioDispatcher)

    override fun observeMedia(key: String): Flow<MediaItem?> = mediaDao.observe(key)
        .map { it?.toDomain() }.flowOn(ioDispatcher)

    override suspend fun synchronize(forceFull: Boolean) = withContext(ioDispatcher) {
        syncMutex.withLock {
            val oldGeneration = metadata.getLong(KEY_GENERATION, Long.MIN_VALUE)
            val generation = currentGeneration()
            if (!forceFull && generation != null && generation == oldGeneration && mediaDao.hasFingerprints()) {
                _syncState.value = _syncState.value.copy(running = false, error = null)
                return@withLock
            }
            _syncState.value = _syncState.value.copy(running = true, indexedItems = 0, error = null)
            try {
                val existing = mediaDao.fingerprints().associateBy { it.key }
                val seen = HashSet<String>(existing.size.coerceAtLeast(1024))
                var lastId = -1L
                var completed = false
                while (!completed) {
                    val batch = queryMediaStorePage(lastId, generation)
                    if (batch.isEmpty()) {
                        completed = true
                    } else {
                        val changed = batch.filter { item ->
                            val old = existing[item.key]
                            old == null || old.dateModifiedSeconds != item.dateModifiedSeconds ||
                                old.sizeBytes != item.sizeBytes || old.generation != item.generation
                        }
                        if (changed.isNotEmpty()) mediaDao.upsert(changed)
                        batch.forEach { seen += it.key }
                        lastId = batch.maxOf { it.id }
                        _syncState.value = _syncState.value.copy(indexedItems = seen.size)
                        if (batch.size < SYNC_PAGE_SIZE) completed = true
                    }
                }
                val removed = existing.keys.filter { it !in seen }
                removed.chunked(500).forEach { mediaDao.deleteByKeys(it) }
                database.analysisDao().removeOrphans()
                val now = System.currentTimeMillis()
                metadata.edit()
                    .putLong(KEY_GENERATION, generation ?: oldGeneration)
                    .putLong(KEY_LAST_SYNC, now)
                    .apply()
                _syncState.value = MediaSyncState(
                    running = false, indexedItems = seen.size, lastSyncEpochMillis = now,
                    lastGeneration = generation, error = null,
                )
            } catch (cancelled: CancellationException) {
                _syncState.value = _syncState.value.copy(running = false)
                throw cancelled
            } catch (error: Exception) {
                _syncState.value = _syncState.value.copy(
                    running = false,
                    error = error.message ?: "Media synchronization failed",
                )
            }
        }
    }

    override suspend fun media(query: MediaQuery, limit: Int?, offset: Int): List<MediaItem> = withContext(ioDispatcher) {
        val settings = settingsRepository.current()
        mediaDao.list(MediaQueryBuilder.build(query, settings, limit, offset).toSupportSQLiteQuery()).map { it.toDomain() }
    }

    override suspend fun media(key: String): MediaItem? = withContext(ioDispatcher) { mediaDao.get(key)?.toDomain() }

    override suspend fun mediaByKeys(keys: List<String>): List<MediaItem> = withContext(ioDispatcher) {
        if (keys.isEmpty()) return@withContext emptyList()
        val found = keys.chunked(900).flatMap { mediaDao.getByKeys(it) }.map { it.toDomain() }.associateBy { it.key }
        keys.mapNotNull { found[it] }
    }

    override suspend fun rename(item: MediaItem, newDisplayName: String): MediaOperationResult = withContext(ioDispatcher) {
        val safeName = safeRename(item.displayName, newDisplayName).getOrElse {
            return@withContext MediaOperationResult.Failure(it.message ?: "Invalid filename", it)
        }
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, safeName) }
        try {
            require(resolver.update(item.uri, values, null, null) == 1) { "MediaStore did not rename this item" }
            synchronize()
            MediaOperationResult.Success
        } catch (error: android.app.RecoverableSecurityException) {
            MediaOperationResult.NeedsConsent(error.userAction.actionIntent.intentSender)
        } catch (error: Exception) {
            MediaOperationResult.Failure(error.message ?: "Rename failed", error)
        }
    }

    override suspend fun setFavorite(item: MediaItem, favorite: Boolean): MediaOperationResult = withContext(ioDispatcher) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, if (favorite) 1 else 0) }
        try {
            require(resolver.update(item.uri, values, null, null) == 1) { "MediaStore did not update this favorite" }
            synchronize()
            MediaOperationResult.Success
        } catch (error: android.app.RecoverableSecurityException) {
            MediaOperationResult.NeedsConsent(error.userAction.actionIntent.intentSender)
        } catch (error: Exception) {
            MediaOperationResult.Failure(error.message ?: "Could not update favorite", error)
        }
    }

    override suspend fun copyTo(item: MediaItem, destinationRelativePath: String): MediaOperationResult = withContext(ioDispatcher) {
        try {
            validateRelativePath(destinationRelativePath)
            insertVerifiedCopy(item, destinationRelativePath)
            synchronize()
            MediaOperationResult.Success
        } catch (error: Exception) {
            MediaOperationResult.Failure(error.message ?: "Copy failed; original preserved", error)
        }
    }

    override suspend fun moveTo(item: MediaItem, destinationRelativePath: String): MediaOperationResult = withContext(ioDispatcher) {
        try {
            validateRelativePath(destinationRelativePath)
            val destination = insertVerifiedCopy(item, destinationRelativePath)
            // A move is destructive only after both bytes match. A same-size source edit must not be discarded.
            val destinationHash = resolver.openInputStream(destination)?.use { sha256(it) }
                ?: throw IOException("Could not verify the destination copy")
            val currentSourceHash = resolver.openInputStream(item.uri)?.use { sha256(it) }
                ?: throw IOException("Could not verify the original before moving")
            require(destinationHash == currentSourceHash) { "The move destination did not match the source; original preserved" }
            val deletion = deleteDirect(item)
            if (deletion == MediaOperationResult.Success) synchronize()
            deletion
        } catch (error: Exception) {
            MediaOperationResult.Failure(error.message ?: "Move failed; original preserved", error)
        }
    }

    override suspend fun deleteDirect(item: MediaItem): MediaOperationResult = withContext(ioDispatcher) {
        try {
            require(resolver.delete(item.uri, null, null) > 0) { "MediaStore did not remove this item" }
            synchronize()
            MediaOperationResult.Success
        } catch (error: android.app.RecoverableSecurityException) {
            MediaOperationResult.NeedsConsent(error.userAction.actionIntent.intentSender)
        } catch (error: Exception) {
            MediaOperationResult.Failure(error.message ?: "Delete failed", error)
        }
    }

    override fun inferType(mimeType: String): MediaType? = when {
        mimeType.startsWith("image/") -> MediaType.PHOTO
        mimeType.startsWith("video/") -> MediaType.VIDEO
        else -> null
    }

    private fun queryMediaStorePage(afterId: Long, generation: Long?): List<MediaEntity> {
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.ORIENTATION,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.IS_FAVORITE,
            MediaStore.MediaColumns.VOLUME_NAME,
        )
        val args = Bundle().apply {
            putString(
                ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?) AND ${MediaStore.MediaColumns._ID} > ?",
            )
            putStringArray(
                ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                arrayOf(
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                    afterId.toString(),
                ),
            )
            putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns._ID))
            putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_ASCENDING)
            putInt(ContentResolver.QUERY_ARG_LIMIT, SYNC_PAGE_SIZE)
        }
        val items = mutableListOf<MediaEntity>()
        resolver.query(filesUri, projection.toTypedArray(), args, null)?.use { cursor ->
            while (cursor.moveToNext()) items += cursor.toMediaEntity(generation)
        } ?: throw IOException("MediaStore is unavailable")
        return items
    }

    private fun Cursor.toMediaEntity(currentGeneration: Long?): MediaEntity {
        val id = long(MediaStore.MediaColumns._ID)
        val volume = string(MediaStore.MediaColumns.VOLUME_NAME).ifBlank { MediaStore.VOLUME_EXTERNAL_PRIMARY }
        val type = when (int(MediaStore.Files.FileColumns.MEDIA_TYPE)) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaType.VIDEO
            else -> MediaType.PHOTO
        }
        val uri = ContentUris.withAppendedId(
            when (type) {
                MediaType.PHOTO -> MediaStore.Images.Media.getContentUri(volume)
                MediaType.VIDEO -> MediaStore.Video.Media.getContentUri(volume)
            }, id,
        )
        val bucketId = long(MediaStore.MediaColumns.BUCKET_ID)
        val relativePath = string(MediaStore.MediaColumns.RELATIVE_PATH)
        val bucketName = string(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME).ifBlank {
            relativePath.trim('/').substringAfterLast('/').ifBlank { "Device media" }
        }
        return MediaEntity(
            key = mediaKey(volume, id), id = id, volumeName = volume, uri = uri.toString(), type = type,
            displayName = string(MediaStore.MediaColumns.DISPLAY_NAME).ifBlank { "Media $id" },
            mimeType = string(MediaStore.MediaColumns.MIME_TYPE).ifBlank { if (type == MediaType.VIDEO) "video/*" else "image/*" },
            sizeBytes = long(MediaStore.MediaColumns.SIZE).coerceAtLeast(0L),
            dateAddedSeconds = long(MediaStore.MediaColumns.DATE_ADDED),
            dateModifiedSeconds = long(MediaStore.MediaColumns.DATE_MODIFIED),
            dateTakenMillis = nullableLong(MediaStore.MediaColumns.DATE_TAKEN),
            width = int(MediaStore.MediaColumns.WIDTH), height = int(MediaStore.MediaColumns.HEIGHT),
            durationMs = if (type == MediaType.VIDEO) nullableLong(MediaStore.MediaColumns.DURATION) else null,
            orientation = int(MediaStore.MediaColumns.ORIENTATION),
            bucketId = bucketId, bucketKey = mediaKey(volume, bucketId), bucketName = bucketName,
            relativePath = relativePath,
            isFavorite = int(MediaStore.MediaColumns.IS_FAVORITE) != 0,
            latitude = null,
            longitude = null,
            generation = currentGeneration ?: 0L,
        )
    }

    private fun currentGeneration(): Long? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching { MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL) }.getOrNull()
    } else null

    private fun insertVerifiedCopy(item: MediaItem, destinationRelativePath: String): Uri {
        val volumes = MediaStore.getExternalVolumeNames(context)
        val volume = if (item.volumeName in volumes) item.volumeName else MediaStore.VOLUME_EXTERNAL_PRIMARY
        val collection = when (item.type) {
            MediaType.PHOTO -> MediaStore.Images.Media.getContentUri(volume)
            MediaType.VIDEO -> MediaStore.Video.Media.getContentUri(volume)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, normalizePath(destinationRelativePath))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            item.dateTakenMillis?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
        }
        val target = resolver.insert(collection, values) ?: throw IOException("Could not create destination media")
        try {
            resolver.openFileDescriptor(target, "w")?.use { descriptor ->
                resolver.openInputStream(item.uri)?.buffered()?.use { input ->
                    FileOutputStream(descriptor.fileDescriptor).use { output ->
                        input.copyTo(output, COPY_BUFFER_BYTES)
                        output.flush()
                        output.fd.sync()
                    }
                } ?: throw IOException("Could not read source media")
            } ?: throw IOException("Could not write destination media")
            val size = resolver.openFileDescriptor(target, "r")?.use { it.statSize } ?: -1L
            if (item.sizeBytes > 0 && size != item.sizeBytes) throw IOException("Destination size verification failed")
            val destinationHash = resolver.openInputStream(target)?.use { sha256(it) }
                ?: throw IOException("Could not verify the destination copy")
            val sourceHash = resolver.openInputStream(item.uri)?.use { sha256(it) }
                ?: throw IOException("Could not verify the source copy")
            require(sourceHash == destinationHash) { "Destination bytes did not match the source" }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            require(resolver.update(target, values, null, null) == 1) { "Destination media was not published" }
            return target
        } catch (error: Exception) {
            runCatching { resolver.delete(target, null, null) }
            throw error
        }
    }

    private fun safeRename(originalName: String, requestedName: String): Result<String> = runCatching {
        val trimmed = requestedName.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= 240) { "Filename must contain 1–240 characters" }
        require(trimmed.none { it == '/' || it == '\\' || it == '\u0000' || it.isISOControl() }) { "Filename contains unsupported characters" }
        require(trimmed != "." && trimmed != "..") { "Invalid filename" }
        val extension = originalName.substringAfterLast('.', "")
        val base = trimmed.substringBeforeLast('.').trim().ifEmpty { throw IllegalArgumentException("Filename cannot be empty") }
        if (extension.isBlank()) base else "$base.$extension"
    }

    private fun validateRelativePath(path: String) {
        require(path.isNotBlank() && !path.startsWith('/') && !path.contains("..")) { "Choose a valid media folder" }
    }

    private fun normalizePath(path: String): String = path.trim().trim('/').let { if (it.isBlank()) "" else "$it/" }

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun Cursor.long(column: String): Long = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) } ?: 0L
    private fun Cursor.nullableLong(column: String): Long? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) }
    private fun Cursor.nullableDouble(column: String): Double? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let { getDouble(it) }
    private fun Cursor.int(column: String): Int = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let { getInt(it) } ?: 0
    private fun Cursor.string(column: String): String = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }.orEmpty()

    private companion object {
        const val SYNC_PAGE_SIZE = 750
        const val COPY_BUFFER_BYTES = 256 * 1024
        const val KEY_GENERATION = "generation"
        const val KEY_LAST_SYNC = "last_sync"
        val filesUri: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    }
}
