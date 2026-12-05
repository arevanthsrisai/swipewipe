package com.swipewipe.data.trash

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import androidx.room.withTransaction
import com.swipewipe.core.database.StorageEventEntity
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.database.TrashEntity
import com.swipewipe.core.database.toDomain
import com.swipewipe.core.database.toEntity
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReclaimedStorage
import com.swipewipe.core.model.RestoreResult
import com.swipewipe.core.model.TrashItem
import com.swipewipe.core.model.TrashPreparation
import com.swipewipe.core.model.TrashState
import com.swipewipe.core.model.mediaKey
import com.swipewipe.domain.repository.SettingsRepository
import com.swipewipe.domain.repository.TrashRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AppTrashRepository(
    private val context: Context,
    private val database: SwipeWipeDatabase,
    private val settingsRepository: SettingsRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : TrashRepository {
    private val resolver = context.contentResolver
    private val trashDao = database.trashDao()
    private val storageDao = database.storageDao()
    private val trashRoot = File(context.filesDir, "recoverable-media")
    // ponytail: a repository-wide lock is sufficient here; use per-item locks only if throughput requires them.
    private val mutationMutex = Mutex()

    override fun observeBin(): Flow<List<TrashItem>> = trashDao.observeBin()
        .map { rows -> rows.map { it.toDomain() } }
        .flowOn(ioDispatcher)

    override suspend fun binItems(): List<TrashItem> = withContext(ioDispatcher) {
        trashDao.binItems().map { it.toDomain() }
    }

    override suspend fun purgeCandidates(): List<TrashItem> = withContext(ioDispatcher) {
        trashDao.purgeCandidates().map { it.toDomain() }
    }

    override suspend fun sessionItems(sessionId: String): List<TrashItem> = withContext(ioDispatcher) {
        trashDao.sessionItems(sessionId).map { it.toDomain() }
    }

    override suspend fun stage(item: MediaItem, sessionId: String?): TrashItem = withContext(ioDispatcher) {
        mutationMutex.withLock {
            val settings = settingsRepository.current()
            require(item.bucketKey !in settings.protectedAlbumKeys) { "This album is protected from cleaning" }
            ensureTrashRoot(item.sizeBytes)
            val id = UUID.randomUUID().toString()
            val destination = File(trashRoot, "$id.${safeExtension(item.displayName, item.mimeType)}")
            check(!destination.exists()) { "Recoverable destination already exists" }
            val now = System.currentTimeMillis()
            val trash = TrashItem(
                id = id, mediaKey = item.key, sessionId = sessionId, originalUri = item.uri,
                originalVolume = item.volumeName, originalMediaId = item.id,
                originalDisplayName = item.displayName, originalRelativePath = item.relativePath,
                storedFilePath = destination.absolutePath, mimeType = item.mimeType, type = item.type,
                sizeBytes = item.sizeBytes, width = item.width, height = item.height,
                durationMs = item.durationMs, dateTakenMillis = item.dateTakenMillis,
                sourceModifiedSeconds = item.dateModifiedSeconds, sourceIsFavorite = item.isFavorite,
                deletedAtMillis = now,
                expiresAtMillis = if (settings.automaticDeletion) now + TimeUnit.DAYS.toMillis(settings.retentionDays.toLong()) else null,
                sha256 = "", state = TrashState.SECURING, restoredUri = null, lastError = null,
            )
            trashDao.upsert(trash.toEntity())
            trash
        }
    }

    override suspend fun secureCopy(trashId: String): TrashPreparation.Ready = withContext(ioDispatcher) {
        mutationMutex.withLock { secureCopyLocked(trashId) }
    }

    private suspend fun secureCopyLocked(trashId: String): TrashPreparation.Ready {
        var entity = requireTrash(trashId)
        if (entity.state == TrashState.IN_BIN) return TrashPreparation.Ready(trashId, null)
        require(entity.state == TrashState.SECURING || entity.state == TrashState.PENDING_ORIGINAL_REMOVAL) {
            "Only staged or pending items can be secured"
        }
        try {
            if (entity.state == TrashState.SECURING) {
                copyAndVerify(entity)
                entity = requireTrash(trashId)
            }
            return requestOriginalRemoval(entity, deferConsent = true)
        } catch (error: Exception) {
            trashDao.get(trashId)?.let { current ->
                trashDao.upsert(current.copy(lastError = error.message ?: error.javaClass.simpleName))
            }
            throw error
        }
    }

    private suspend fun copyAndVerify(entity: TrashEntity) {
        val finalFile = File(entity.storedFilePath)
        val temporary = temporaryFile(finalFile)
        temporary.delete()
        ensureTrashRoot(entity.sizeBytes)
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        resolver.openInputStream(Uri.parse(entity.originalUri))?.buffered()?.use { input ->
            FileOutputStream(temporary, false).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    copied += count
                }
                output.flush()
                output.fd.sync()
            }
        } ?: throw FileNotFoundException("Original media could not be opened; no original was removed")
        if (entity.sizeBytes > 0 && copied != entity.sizeBytes) {
            temporary.delete()
            throw IOException("Copy size mismatch ($copied/${entity.sizeBytes} bytes); original preserved")
        }
        if (finalFile.exists() || !temporary.renameTo(finalFile)) {
            temporary.delete()
            throw IOException("Could not commit the recoverable copy; original preserved")
        }
        val actualHash = sha256(finalFile)
        val streamHash = digest.digest().toHex()
        if (actualHash != streamHash || finalFile.length() != copied) {
            finalFile.delete()
            throw IOException("Recoverable copy verification failed; original preserved")
        }
        // This durable row transition is the only path that permits original removal.
        trashDao.upsert(entity.copy(
            sizeBytes = copied,
            sha256 = actualHash,
            state = TrashState.PENDING_ORIGINAL_REMOVAL,
            lastError = null,
        ))
    }

    private suspend fun requestOriginalRemoval(
        entity: TrashEntity,
        deferConsent: Boolean = false,
    ): TrashPreparation.Ready {
        verifyRecoverableFile(entity)
        val originalUri = Uri.parse(entity.originalUri)
        when (uriPresence(originalUri)) {
            UriPresence.MISSING -> {
                markOriginalRemoved(entity)
                return TrashPreparation.Ready(entity.id, null)
            }
            UriPresence.UNKNOWN -> throw IOException("Original media state is unknown; both copies are preserved")
            UriPresence.EXISTS -> verifyOriginalMatches(entity)
        }

        try {
            // Re-check after hashing the original so that check is also immediately adjacent to deletion.
            verifyRecoverableFile(entity)
            resolver.delete(originalUri, null, null)
            when (uriPresence(originalUri)) {
                UriPresence.MISSING -> {
                    markOriginalRemoved(entity)
                    return TrashPreparation.Ready(entity.id, null)
                }
                UriPresence.UNKNOWN -> throw IOException("Original removal could not be verified; both copies are preserved")
                UriPresence.EXISTS -> throw IOException("Android did not remove the original; both copies are preserved")
            }
        } catch (error: android.app.RecoverableSecurityException) {
            if (deferConsent) {
                // Swipe-to-clean stays interruption-free: the verified copy remains in the bin while
                // the original is still present. Android requires approval before permanent removal.
                trashDao.upsert(entity.copy(
                    state = TrashState.PENDING_ORIGINAL_REMOVAL,
                    lastError = CONSENT_REQUIRED_BEFORE_PURGE,
                ))
                return TrashPreparation.Ready(entity.id, null)
            }
            val sender = deletionConsent(entity, error)
            trashDao.upsert(entity.copy(
                state = TrashState.PENDING_ORIGINAL_REMOVAL,
                lastError = "Waiting for Android deletion approval",
            ))
            return TrashPreparation.Ready(entity.id, sender)
        } catch (error: SecurityException) {
            throw IOException("Android denied original removal. The verified recoverable copy and original are preserved.", error)
        }
    }

    private suspend fun markOriginalRemoved(entity: TrashEntity) {
        // Never mark IN_BIN based on a delete count or an indeterminate provider result.
        verifyRecoverableFile(entity)
        trashDao.upsert(entity.copy(state = TrashState.IN_BIN, restoredUri = null, lastError = null))
    }

    private fun verifyOriginalMatches(entity: TrashEntity) {
        val originalHash = resolver.openInputStream(Uri.parse(entity.originalUri))?.use { sha256(it) }
            ?: throw FileNotFoundException("Original media could not be opened; no original was removed")
        if (originalHash != entity.sha256) {
            throw IOException("Original media changed after it was secured; original and backup are preserved")
        }
    }

    private fun deletionConsent(
        entity: TrashEntity,
        recoverable: android.app.RecoverableSecurityException,
    ): IntentSender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        MediaStore.createDeleteRequest(resolver, listOf(Uri.parse(entity.originalUri))).intentSender
    } else {
        recoverable.userAction.actionIntent.intentSender
    }

    override suspend fun completeOriginalRemoval(trashId: String, originalRemoved: Boolean) = withContext(ioDispatcher) {
        mutationMutex.withLock { completeOriginalRemovalLocked(trashId, originalRemoved) }
    }

    private suspend fun completeOriginalRemovalLocked(trashId: String, originalRemoved: Boolean) {
        val entity = requireTrash(trashId)
        require(entity.state == TrashState.SECURING || entity.state == TrashState.PENDING_ORIGINAL_REMOVAL) {
            "Only staged or pending items can complete original removal"
        }
        if (!originalRemoved) {
            cancelStagedLocked(trashId)
            return
        }
        // Approval grants write access; it is not evidence that the original disappeared.
        val result = requestOriginalRemoval(entity)
        if (result.consentIntentSender != null) {
            throw IOException("Original still exists; Android deletion approval is still required")
        }
    }

    override suspend fun preparePermanentDeletion(trashIds: List<String>): TrashPreparation.Ready =
        withContext(ioDispatcher) {
            mutationMutex.withLock { preparePermanentDeletionLocked(trashIds) }
        }

    private suspend fun preparePermanentDeletionLocked(trashIds: List<String>): TrashPreparation.Ready {
        val uniqueIds = trashIds.distinct()
        require(uniqueIds.isNotEmpty()) { "No recycle-bin items were selected" }
        val pendingUris = mutableListOf<Uri>()
        uniqueIds.forEach { id ->
            val entity = requireTrash(id)
            require(entity.state == TrashState.IN_BIN || entity.state == TrashState.PENDING_ORIGINAL_REMOVAL) {
                "Only recoverable bin items can be permanently deleted"
            }
            if (entity.state != TrashState.PENDING_ORIGINAL_REMOVAL) return@forEach
            verifyRecoverableFile(entity)
            when (val presence = uriPresence(Uri.parse(entity.originalUri))) {
                UriPresence.MISSING -> markOriginalRemoved(entity)
                UriPresence.UNKNOWN -> throw IOException("Original media state is unknown; permanent deletion was not started")
                UriPresence.EXISTS -> {
                    verifyOriginalMatches(entity)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        pendingUris += Uri.parse(entity.originalUri)
                    } else {
                        val prepared = requestOriginalRemoval(entity)
                        prepared.consentIntentSender?.let { sender ->
                            return TrashPreparation.Ready(entity.id, sender)
                        }
                    }
                }
            }
        }
        if (pendingUris.isEmpty()) return TrashPreparation.Ready(uniqueIds.first(), null)
        // One system approval covers every pending original on Android 11+.
        val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStore.createDeleteRequest(resolver, pendingUris).intentSender
        } else {
            throw IOException("Batched Android deletion approval is unavailable")
        }
        trashDao.getByIds(pendingIdsFor(pendingUris)).forEach { entity ->
            trashDao.upsert(entity.copy(
                state = TrashState.PENDING_ORIGINAL_REMOVAL,
                lastError = "Waiting for batched Android deletion approval",
            ))
        }
        return TrashPreparation.Ready(uniqueIds.first(), sender)
    }

    private suspend fun pendingIdsFor(uris: List<Uri>): List<String> =
        trashDao.purgeCandidates().filter { entity ->
            entity.state == TrashState.PENDING_ORIGINAL_REMOVAL && entity.originalUri in uris.map(Uri::toString)
        }.map { it.id }

    override suspend fun completeOriginalRemovalBatch(trashIds: List<String>, approved: Boolean) =
        withContext(ioDispatcher) {
            mutationMutex.withLock {
                trashIds.distinct().forEach { id ->
                    val entity = trashDao.get(id) ?: return@forEach
                    if (entity.state != TrashState.PENDING_ORIGINAL_REMOVAL) return@forEach
                    if (!approved) {
                        trashDao.upsert(entity.copy(lastError = "Android deletion approval was denied; the recoverable copy is retained"))
                    } else {
                        runCatching { completeOriginalRemovalLocked(id, true) }
                    }
                }
            }
        }

    override suspend fun cancelStaged(trashId: String) = withContext(ioDispatcher) {
        mutationMutex.withLock { cancelStagedLocked(trashId) }
    }

    private suspend fun cancelStagedLocked(trashId: String) {
        val entity = requireTrash(trashId)
        require(entity.state == TrashState.SECURING || entity.state == TrashState.PENDING_ORIGINAL_REMOVAL) {
            "An item already in the bin must be restored, not cancelled"
        }
        when (uriPresence(Uri.parse(entity.originalUri))) {
            UriPresence.EXISTS -> Unit
            UriPresence.MISSING -> throw IOException("Original is missing; restore the secured copy instead")
            UriPresence.UNKNOWN -> throw IOException("Original state is unknown; the staged copy is retained")
        }

        // Row-first cancellation closes the crash window where a retry could remove the original
        // after its backup had been discarded. A crash after this point can only leave an orphan file.
        check(trashDao.deleteStaged(trashId) == 1) { "Trash item changed while cancellation was in progress" }
        val entityFile = File(entity.storedFilePath)
        if (entityFile.exists() && !entityFile.delete()) {
            Log.w(TAG, "Could not remove cancelled backup; original remains in place")
        }
        val temp = temporaryFile(entityFile)
        if (temp.exists() && !temp.delete()) {
            Log.w(TAG, "Could not remove cancelled temporary copy")
        }
    }

    override suspend fun restore(trashId: String): RestoreResult = withContext(ioDispatcher) {
        mutationMutex.withLock { restoreLocked(trashId) }
    }

    private suspend fun restoreLocked(trashId: String): RestoreResult {
        val entity = requireTrash(trashId)
        if (entity.state == TrashState.RESTORING && entity.restoredUri != null) {
            return resumeRestore(entity)
        }
        require(entity.state != TrashState.PURGING) { "An item being purged cannot be restored" }

        if (entity.state == TrashState.SECURING || entity.state == TrashState.PENDING_ORIGINAL_REMOVAL) {
            when (uriPresence(Uri.parse(entity.originalUri))) {
                UriPresence.EXISTS -> {
                    cancelStagedLocked(trashId)
                    val original = Uri.parse(entity.originalUri)
                    return RestoreResult(
                        trashId = trashId,
                        restoredUri = original,
                        restoredMediaKey = mediaKey(entity.originalVolume, ContentUris.parseId(original)),
                        restoredToOriginalLocation = true,
                    )
                }
                UriPresence.MISSING -> Unit // A verified backup can be restored below.
                UriPresence.UNKNOWN -> throw IOException("Original state is unknown; restoration was not started")
            }
        } else if (uriPresence(Uri.parse(entity.originalUri)) == UriPresence.UNKNOWN) {
            throw IOException("Original state is unknown; restoration was not started")
        }

        verifyRecoverableFile(entity)
        val collection = collectionForRestore(entity)
        val relativePath = normalizeRelativePath(entity.originalRelativePath, entity.type)
        val displayName = availableDisplayName(collection, relativePath, entity.originalDisplayName)
        val working = entity.copy(state = TrashState.RESTORING, restoredUri = null, lastError = null)
        trashDao.upsert(working)

        var insertedUri: Uri? = null
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, entity.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                entity.dateTakenMillis?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
            }
            val target = resolver.insert(collection, values)
                ?: throw IOException("Could not create the restored MediaStore item")
            insertedUri = target

            // Persist the target before copying. COPY_PENDING resumes against this URI, never a new insert.
            trashDao.upsert(working.copy(restoredUri = target.toString(), lastError = RESTORE_COPY_PENDING))
            copyAndVerifyRestoration(working, target)
            trashDao.upsert(requireTrash(trashId).copy(lastError = RESTORE_PUBLISH_PENDING))
            publishRestored(target)
            val published = requireTrash(trashId).copy(
                state = TrashState.RESTORING,
                restoredUri = target.toString(),
                lastError = null,
            )
            trashDao.upsert(published)
            return restoreResult(published, target)
        } catch (error: Exception) {
            val current = trashDao.get(trashId)
            if (current != null && current.restoredUri == null) {
                insertedUri?.let { uri ->
                    // Only an unrecorded, unverified insertion is safe to clean up.
                    runCatching { resolver.delete(uri, null, null) }
                }
                current?.let {
                    trashDao.upsert(it.copy(lastError = error.message ?: error.javaClass.simpleName))
                }
            } else {
                Log.w(TAG, "Restore paused at a recoverable durable phase", error)
            }
            throw error
        }
    }

    private suspend fun resumeRestore(entity: TrashEntity): RestoreResult {
        val target = Uri.parse(entity.restoredUri!!)
        val metadata = queryUriMetadata(target)
        when (metadata.presence) {
            UriPresence.EXISTS -> Unit
            UriPresence.MISSING -> throw IOException("Recorded restored media is missing; backup and trash row are retained")
            UriPresence.UNKNOWN -> throw IOException("Restored media state is unknown; backup and trash row are retained")
        }

        when (entity.lastError) {
            RESTORE_COPY_PENDING -> {
                copyAndVerifyRestoration(entity, target)
                trashDao.upsert(requireTrash(entity.id).copy(lastError = RESTORE_PUBLISH_PENDING))
                publishRestored(target)
                trashDao.upsert(requireTrash(entity.id).copy(lastError = null))
            }
            RESTORE_PUBLISH_PENDING -> {
                if (metadata.isPending != false) publishRestored(target)
                trashDao.upsert(requireTrash(entity.id).copy(lastError = null))
            }
            else -> {
                // A normal RESTORING row is already verified and needs no backup. Avoid requiring
                // a redundant provider update when an earlier publish is already visible.
                if (metadata.isPending != false) publishRestored(target)
                if (entity.lastError != null) {
                    trashDao.upsert(requireTrash(entity.id).copy(lastError = null))
                }
            }
        }
        return restoreResult(requireTrash(entity.id), target)
    }

    private fun copyAndVerifyRestoration(entity: TrashEntity, target: Uri) {
        val backup = File(entity.storedFilePath)
        verifyRecoverableFile(entity)
        copyFileToUri(backup, target)
        val restoredSize = resolver.openFileDescriptor(target, "r")?.use { it.statSize } ?: -1L
        if (restoredSize != backup.length()) throw IOException("Restored file size verification failed")
        val restoredHash = resolver.openInputStream(target)?.use { sha256(it) }
            ?: throw IOException("Could not verify restored media")
        if (restoredHash != entity.sha256) throw IOException("Restored media hash verification failed")
    }

    private fun publishRestored(target: Uri) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        if (resolver.update(target, values, null, null) <= 0) {
            throw IOException("Android did not publish the restored media")
        }
        val metadata = queryUriMetadata(target)
        if (metadata.presence != UriPresence.EXISTS || metadata.isPending != false) {
            throw IOException("Published restored media could not be verified")
        }
    }

    private fun restoreResult(entity: TrashEntity, target: Uri): RestoreResult {
        val metadata = queryUriMetadata(target)
        // A root-level original ("") has no restorable location: the fallback in
        // normalizeRelativePath relocates it into Pictures/ or Movies/, so it is never
        // reported as restored to its original location.
        val originalLocationExists = entity.originalRelativePath.isNotBlank() && entity.originalRelativePath != "/"
        return RestoreResult(
            trashId = entity.id,
            restoredUri = target,
            restoredMediaKey = mediaKey(MediaStore.getVolumeName(target), ContentUris.parseId(target)),
            restoredToOriginalLocation = originalLocationExists &&
                metadata.presence == UriPresence.EXISTS &&
                metadata.displayName == entity.originalDisplayName &&
                sameRelativePath(metadata.relativePath, normalizeRelativePath(entity.originalRelativePath, entity.type)),
        )
    }

    override suspend fun finalizeRestore(trashId: String) = withContext(ioDispatcher) {
        mutationMutex.withLock { finalizeRestoreLocked(trashId) }
    }

    private suspend fun finalizeRestoreLocked(trashId: String) {
        val entity = requireTrash(trashId)
        require(entity.state == TrashState.RESTORING && entity.restoredUri != null) {
            "Only a verified restoration can be finalized"
        }
        require(entity.lastError != RESTORE_COPY_PENDING && entity.lastError != RESTORE_PUBLISH_PENDING) {
            "Restored media has not completed publication"
        }
        val restoredUri = Uri.parse(entity.restoredUri!!)
        val metadata = queryUriMetadata(restoredUri)
        when (metadata.presence) {
            UriPresence.EXISTS -> Unit
            UriPresence.MISSING -> throw IOException("Restored media is missing; backup and trash row are retained")
            UriPresence.UNKNOWN -> throw IOException("Restored media state is unknown; backup and trash row are retained")
        }
        if (metadata.isPending != false) publishRestored(restoredUri)

        val backup = File(entity.storedFilePath)
        if (backup.exists() && !backup.delete()) {
            throw IOException("Restored media is valid, but its backup could not be removed")
        }
        val temp = temporaryFile(backup)
        if (temp.exists() && !temp.delete()) Log.w(TAG, "Could not remove restore temporary copy")
        // Retrying after backup deletion but before this row delete is safe: the restored URI remains durable.
        check(trashDao.deleteRestoring(trashId) == 1) { "Restored trash row changed during finalization" }
    }

    override suspend fun restoreAll(): List<RestoreResult> = withContext(ioDispatcher) {
        mutationMutex.withLock {
            trashDao.purgeCandidates().map { item ->
                restoreLocked(item.id).also {
                    if (trashDao.get(item.id)?.state == TrashState.RESTORING) finalizeRestoreLocked(item.id)
                }
            }
        }
    }

    override suspend fun permanentlyDelete(trashIds: List<String>): ReclaimedStorage = withContext(ioDispatcher) {
        mutationMutex.withLock { permanentlyDeleteLocked(trashIds) }
    }

    private suspend fun permanentlyDeleteLocked(trashIds: List<String>): ReclaimedStorage {
        var reclaimed = 0L
        var count = 0
        trashIds.distinct().forEach { id ->
            var entity = requireTrash(id)
            if (entity.state == TrashState.PENDING_ORIGINAL_REMOVAL) {
                // Permanent deletion must never discard a backup while Android still owns the original.
                when (uriPresence(Uri.parse(entity.originalUri))) {
                    UriPresence.MISSING -> markOriginalRemoved(entity)
                    UriPresence.UNKNOWN -> throw IOException("Original media state is unknown; permanent deletion was not started")
                    UriPresence.EXISTS -> throw IOException("Android deletion approval is still required before permanent deletion")
                }
                entity = requireTrash(id)
            }
            require(entity.state == TrashState.IN_BIN) { "Only recoverable bin items can be permanently deleted" }
            val file = File(entity.storedFilePath)
            val existed = file.exists()
            val actualBytes = if (existed) file.length() else 0L
            // Snapshot actual bytes before reconciliation can observe PURGING or remove the file.
            val purging = entity.copy(state = TrashState.PURGING, sizeBytes = actualBytes, lastError = null)
            trashDao.upsert(purging)
            if (existed && !file.delete()) {
                val current = requireTrash(id)
                verifyRecoverableFile(current)
                trashDao.upsert(current.copy(
                    state = TrashState.IN_BIN,
                    lastError = "Permanent deletion failed; recoverable copy retained",
                ))
                throw IOException("Could not permanently delete ${entity.originalDisplayName}")
            }
            val temp = temporaryFile(file)
            if (temp.exists() && !temp.delete()) Log.w(TAG, "Could not remove purge temporary copy")
            if (deletePurgingRowAndAccount(purging, actualBytes)) {
                reclaimed += actualBytes
                count++
            }
        }
        return ReclaimedStorage(reclaimed, count)
    }

    private suspend fun deletePurgingRowAndAccount(entity: TrashEntity, actualBytes: Long): Boolean {
        var rowDeleted = false
        database.withTransaction {
            rowDeleted = trashDao.deletePurging(entity.id) == 1
            if (rowDeleted && actualBytes > 0L) {
                storageDao.insertEvent(StorageEventEntity(
                    sessionId = entity.sessionId,
                    createdAtMillis = System.currentTimeMillis(),
                    reclaimedBytes = actualBytes,
                    itemCount = 1,
                    kind = StorageEventEntity.Kind.PERMANENT_TRASH_DELETION,
                ))
                entity.sessionId?.let { sessionId ->
                    storageDao.addSessionReclaimedBytes(sessionId, actualBytes)
                    storageDao.addHistoryReclaimedBytes(sessionId, actualBytes)
                }
            }
        }
        return rowDeleted
    }

    override suspend fun emptyBin(): ReclaimedStorage = withContext(ioDispatcher) {
        mutationMutex.withLock { permanentlyDeleteLocked(trashDao.purgeCandidates().map { it.id }) }
    }

    override suspend fun purgeExpired(nowMillis: Long): ReclaimedStorage = withContext(ioDispatcher) {
        mutationMutex.withLock {
            if (!settingsRepository.current().automaticDeletion) return@withLock ReclaimedStorage(0, 0)
            permanentlyDeleteLocked(trashDao.expired(nowMillis).map { it.id })
        }
    }

    override suspend fun reconcileInterruptedOperations() = withContext(ioDispatcher) {
        mutationMutex.withLock {
            trashDao.interruptedItems().forEach { entity ->
                val file = File(entity.storedFilePath)
                when (entity.state) {
                    TrashState.SECURING -> {
                        val temp = temporaryFile(file)
                        if (temp.exists() && !temp.delete()) Log.w(TAG, "Could not remove interrupted temporary copy")
                        trashDao.upsert(entity.copy(lastError = "Copy interrupted; the original was not removed"))
                    }
                    TrashState.PENDING_ORIGINAL_REMOVAL -> {
                        if (uriPresence(Uri.parse(entity.originalUri)) == UriPresence.MISSING) {
                            runCatching { markOriginalRemoved(entity) }.onFailure {
                                Log.w(TAG, "Pending item could not be reconciled", it)
                            }
                        }
                    }
                    TrashState.RESTORING -> {
                        val restored = entity.restoredUri?.let(Uri::parse)
                        if (restored != null) {
                            when (uriPresence(restored)) {
                                UriPresence.EXISTS -> {
                                    if (entity.lastError == null) {
                                        runCatching { finalizeRestoreLocked(entity.id) }.onFailure {
                                            Log.w(TAG, "Verified restore finalization was deferred", it)
                                        }
                                    }
                                }
                                UriPresence.MISSING -> restoreBackupToBin(entity, file)
                                UriPresence.UNKNOWN -> Unit
                            }
                        } else {
                            restoreBackupToBin(entity, file)
                        }
                    }
                    TrashState.PURGING -> {
                        val actualBytes = entity.sizeBytes
                        if (file.exists() && !file.delete()) {
                            runCatching {
                                verifyRecoverableFile(entity)
                                trashDao.upsert(entity.copy(
                                    state = TrashState.IN_BIN,
                                    lastError = "Permanent deletion interrupted",
                                ))
                            }
                        } else {
                            val temp = temporaryFile(file)
                            if (temp.exists() && !temp.delete()) Log.w(TAG, "Could not remove purge temporary copy")
                            deletePurgingRowAndAccount(entity, actualBytes)
                        }
                    }
                    TrashState.IN_BIN -> Unit
                }
            }
        }
    }

    private suspend fun restoreBackupToBin(entity: TrashEntity, file: File) {
        if (!file.exists()) return
        runCatching {
            verifyRecoverableFile(entity)
            trashDao.upsert(entity.copy(
                state = TrashState.IN_BIN,
                restoredUri = null,
                lastError = "Restore interrupted; recoverable copy retained",
            ))
        }.onFailure { Log.w(TAG, "Restore could not be returned to the bin", it) }
    }

    override suspend fun applyRetentionPolicy() = withContext(ioDispatcher) {
        mutationMutex.withLock {
            val settings = settingsRepository.current()
            trashDao.updateRetention(
                automatic = settings.automaticDeletion,
                retentionMillis = TimeUnit.DAYS.toMillis(settings.retentionDays.toLong()),
            )
        }
    }

    private suspend fun requireTrash(id: String): TrashEntity = trashDao.get(id) ?: error("Trash item no longer exists")

    private fun ensureTrashRoot(requiredBytes: Long) {
        if (!trashRoot.exists() && !trashRoot.mkdirs()) throw IOException("Could not create recoverable storage")
        val available = StatFs(trashRoot.absolutePath).availableBytes
        val required = requiredBytes.coerceAtLeast(0L) + SAFETY_RESERVE_BYTES
        if (available < required) throw IOException("Not enough free storage for a verified recoverable copy")
    }

    private fun verifyRecoverableFile(entity: TrashEntity) {
        val file = File(entity.storedFilePath)
        if (!file.isFile || file.length() != entity.sizeBytes || entity.sha256.isBlank()) {
            throw IOException("The recoverable copy is missing or incomplete")
        }
        if (sha256(file) != entity.sha256) throw IOException("The recoverable copy failed integrity verification")
    }

    private fun copyFileToUri(source: File, target: Uri) {
        resolver.openFileDescriptor(target, "rwt")?.use { descriptor ->
            FileInputStream(source).buffered().use { input ->
                FileOutputStream(descriptor.fileDescriptor).use { output ->
                    input.copyTo(output, COPY_BUFFER_BYTES)
                    output.flush()
                    output.fd.sync()
                }
            }
        } ?: throw IOException("Could not open restored media for writing")
    }

    private fun collectionForRestore(entity: TrashEntity): Uri {
        val volumes = MediaStore.getExternalVolumeNames(context)
        val volume = if (entity.originalVolume in volumes) entity.originalVolume else MediaStore.VOLUME_EXTERNAL_PRIMARY
        return when (entity.type) {
            MediaType.PHOTO -> MediaStore.Images.Media.getContentUri(volume)
            MediaType.VIDEO -> MediaStore.Video.Media.getContentUri(volume)
        }
    }

    private fun availableDisplayName(collection: Uri, relativePath: String, originalName: String): String {
        val base = originalName.substringBeforeLast('.', originalName)
        val extension = originalName.substringAfterLast('.', "").takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
        var candidate = originalName
        var suffix = 1
        while (displayNameExists(collection, relativePath, candidate)) {
            candidate = if (suffix == 1) "$base (restored)$extension" else "$base (restored $suffix)$extension"
            suffix++
            if (suffix > 10_000) throw IOException("Could not choose a restoration filename")
        }
        return candidate
    }

    private fun displayNameExists(collection: Uri, relativePath: String, displayName: String): Boolean {
        val pathSelection = if (relativePath == "/") {
            "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} IS NULL OR ${MediaStore.MediaColumns.RELATIVE_PATH} = '')"
        } else {
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        }
        return try {
            val cursor = resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "$pathSelection AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                arrayOf(relativePath, displayName), null,
            ) ?: return true
            cursor.use { it.moveToFirst() }
        } catch (_: Exception) {
            true
        }
    }

    private enum class UriPresence { EXISTS, MISSING, UNKNOWN }

    private data class UriMetadata(
        val presence: UriPresence,
        val isPending: Boolean? = null,
        val displayName: String? = null,
        val relativePath: String? = null,
    )

    private fun uriPresence(uri: Uri): UriPresence = queryUriMetadata(uri).presence

    private fun queryUriMetadata(uri: Uri): UriMetadata = try {
        val cursor = resolver.query(
            uri,
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.IS_PENDING,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
            ),
            null, null, null,
        ) ?: return UriMetadata(UriPresence.UNKNOWN)
        cursor.use {
            if (!it.moveToFirst()) return UriMetadata(UriPresence.MISSING)
            val pendingColumn = it.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
            val nameColumn = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val pathColumn = it.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            UriMetadata(
                presence = UriPresence.EXISTS,
                isPending = if (pendingColumn >= 0 && !it.isNull(pendingColumn)) it.getInt(pendingColumn) != 0 else null,
                displayName = if (nameColumn >= 0 && !it.isNull(nameColumn)) it.getString(nameColumn) else null,
                relativePath = if (pathColumn >= 0 && !it.isNull(pathColumn)) it.getString(pathColumn) else null,
            )
        }
    } catch (_: FileNotFoundException) {
        UriMetadata(UriPresence.MISSING)
    } catch (_: Exception) {
        // Permission and provider failures are indeterminate, never proof of deletion or restoration.
        UriMetadata(UriPresence.UNKNOWN)
    }

    private fun normalizeRelativePath(path: String, type: MediaType): String {
        // Android rejects MediaStore inserts whose RELATIVE_PATH is blank or "/" ("Primary
        // directory null not allowed; allowed directories are [DCIM, Pictures]"), so root-level
        // originals fall back to a permitted top-level directory per media type.
        if (path.isBlank() || path == "/") {
            return when (type) {
                MediaType.PHOTO -> Environment.DIRECTORY_PICTURES + "/"
                MediaType.VIDEO -> Environment.DIRECTORY_MOVIES + "/"
            }
        }
        require(!path.startsWith('/') && !path.startsWith('\\') && !path.contains('\\')) {
            "Unsafe original media path"
        }
        require(path.split('/').none { it == ".." }) { "Unsafe original media path" }
        return path.trimEnd('/') + "/"
    }

    private fun sameRelativePath(actual: String?, expected: String): Boolean = if (expected == "/") {
        actual == null || actual.isBlank() || actual == "/"
    } else {
        actual?.takeIf { it.isNotBlank() }?.let { it.trimEnd('/') + "/" } == expected
    }

    private fun safeExtension(displayName: String, mimeType: String): String {
        val fromName = displayName.substringAfterLast('.', "").lowercase()
        val extension = fromName.ifBlank {
            when {
                mimeType.startsWith("video/") -> "mp4"
                mimeType == "image/png" -> "png"
                mimeType == "image/webp" -> "webp"
                else -> "jpg"
            }
        }
        return extension.filter { it.isLetterOrDigit() }.take(10).ifBlank { "media" }
    }

    private fun temporaryFile(destination: File): File = File(destination.parentFile, destination.name + ".part")

    private fun sha256(file: File): String = FileInputStream(file).buffered().use { sha256(it) }

    private fun sha256(input: java.io.InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) digest.update(buffer, 0, count)
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "AppTrashRepository"
        const val COPY_BUFFER_BYTES = 256 * 1024
        const val SAFETY_RESERVE_BYTES = 32L * 1024L * 1024L
        const val RESTORE_COPY_PENDING = "SwipeWipe: restore copy pending"
        const val RESTORE_PUBLISH_PENDING = "SwipeWipe: restore publish pending"
        const val CONSENT_REQUIRED_BEFORE_PURGE = "SwipeWipe: Android approval is required before permanent deletion"
    }
}
