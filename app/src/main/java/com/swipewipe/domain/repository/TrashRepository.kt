package com.swipewipe.domain.repository

import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.ReclaimedStorage
import com.swipewipe.core.model.RestoreResult
import com.swipewipe.core.model.TrashItem
import com.swipewipe.core.model.TrashPreparation
import kotlinx.coroutines.flow.Flow

interface TrashRepository {
    fun observeBin(): Flow<List<TrashItem>>
    suspend fun binItems(): List<TrashItem>
    suspend fun purgeCandidates(): List<TrashItem>
    suspend fun stage(item: MediaItem, sessionId: String? = null): TrashItem
    suspend fun secureCopy(trashId: String): TrashPreparation.Ready
    suspend fun completeOriginalRemoval(trashId: String, originalRemoved: Boolean)
    suspend fun cancelStaged(trashId: String)
    suspend fun restore(trashId: String): RestoreResult
    suspend fun finalizeRestore(trashId: String)
    suspend fun restoreAll(): List<RestoreResult>
    suspend fun sessionItems(sessionId: String): List<TrashItem>
    suspend fun preparePermanentDeletion(trashIds: List<String>): TrashPreparation.Ready
    suspend fun completeOriginalRemovalBatch(trashIds: List<String>, approved: Boolean)
    suspend fun permanentlyDelete(trashIds: List<String>): ReclaimedStorage
    suspend fun emptyBin(): ReclaimedStorage
    suspend fun purgeExpired(nowMillis: Long = System.currentTimeMillis()): ReclaimedStorage
    suspend fun reconcileInterruptedOperations()
    suspend fun applyRetentionPolicy()
}
