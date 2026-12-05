package com.swipewipe.data.review

import android.net.Uri
import androidx.paging.PagingData
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.database.TrashEntity
import com.swipewipe.core.model.TrashState
import com.swipewipe.core.model.Album
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaOperationResult
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSyncState
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.model.ReviewOrder
import com.swipewipe.core.model.ReviewSessionConfig
import com.swipewipe.domain.repository.MediaRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RoomReviewRepositoryTest {
    private lateinit var database: SwipeWipeDatabase
    private lateinit var repository: RoomReviewRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            SwipeWipeDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun skipUndoAndDeleteCountersSurviveSessionReload() = runTest {
        val items = listOf(media("a", 100), media("b", 200), media("c", 300))
        repository = RoomReviewRepository(database, FakeMediaRepository(items), UnconfinedTestDispatcher(testScheduler))
        val session = repository.startSession(ReviewSessionConfig(order = ReviewOrder.CHRONOLOGICAL))
        assertEquals(3, session.totalItems)

        repository.recordDecision(session.id, ReviewDecision.SKIP)
        repository.session(session.id)!!.let {
            assertEquals(0, it.reviewedCount)
            assertEquals(1, it.currentPosition)
        }
        repository.recordDecision(session.id, ReviewDecision.KEEP)
        repository.session(session.id)!!.let {
            assertEquals(1, it.reviewedCount)
            assertEquals(1, it.keptPhotos)
        }
        val undone = repository.undo(session.id)
        assertEquals(ReviewDecision.KEEP, undone?.decision)
        assertEquals(1, repository.session(session.id)!!.currentPosition)

        database.trashDao().upsert(trash("trash-b", session.id, "b", 200L))
        repository.recordDecision(session.id, ReviewDecision.DELETE, "trash-b")
        repository.session(session.id)!!.let {
            assertEquals(1, it.deletedPhotos)
            assertEquals(200L, it.markedBytes)
        }
        val reloaded = repository.resumeLatestSession()
        assertEquals(session.id, reloaded?.id)
        assertEquals(2, reloaded?.currentPosition)
    }

    @Test
    fun deleteDecisionCannotExistWithoutRecoverableTrashReference() = runTest {
        repository = RoomReviewRepository(database, FakeMediaRepository(listOf(media("a", 100))), UnconfinedTestDispatcher(testScheduler))
        val session = repository.startSession(ReviewSessionConfig())
        var rejected = false
        try {
            repository.recordDecision(session.id, ReviewDecision.DELETE)
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertEquals(true, rejected)
        assertEquals(0, repository.session(session.id)!!.currentPosition)
    }

    @Test
    fun deleteDecisionUsesRecoverableSnapshotWhenLiveMediaIsSynchronizedAway() = runTest {
        repository = RoomReviewRepository(database, FakeMediaRepository(listOf(media("a", 100))), UnconfinedTestDispatcher(testScheduler))
        val session = repository.startSession(ReviewSessionConfig())
        val trash = trash("secured", session.id, "a", 100L)
        database.trashDao().upsert(trash)
        val action = repository.recordDecision(session.id, ReviewDecision.DELETE, trash.id)
        assertEquals(ReviewDecision.DELETE, action.decision)
        assertEquals(100L, repository.session(session.id)!!.markedBytes)
    }

    @Test
    fun deleteUndoRemapsRestoredMediaIdentity() = runTest {
        repository = RoomReviewRepository(database, FakeMediaRepository(listOf(media("a", 100), media("external_primary:999", 100))), UnconfinedTestDispatcher(testScheduler))
        val session = repository.startSession(ReviewSessionConfig())
        database.trashDao().upsert(trash("secured", session.id, "a", 100L))
        repository.recordDecision(session.id, ReviewDecision.DELETE, "secured")
        val action = repository.undo(session.id, "external_primary:999")
        assertNotNull(action)
        assertEquals(0, repository.session(session.id)!!.currentPosition)
        val progress = repository.observeProgress(session.id).first()
        assertEquals("external_primary:999", progress.current?.key)
    }

    @Test
    fun undoDoesNotErasePreviousReviewStateForSkip() = runTest {
        repository = RoomReviewRepository(database, FakeMediaRepository(listOf(media("a", 100))), UnconfinedTestDispatcher(testScheduler))
        val session = repository.startSession(ReviewSessionConfig())
        repository.recordDecision(session.id, ReviewDecision.KEEP)
        // Simulate a second session selecting the same media and using SKIP.
        val second = repository.startSession(ReviewSessionConfig())
        repository.recordDecision(second.id, ReviewDecision.SKIP)
        repository.undo(second.id)
        assertEquals(ReviewDecision.KEEP, database.reviewDao().reviewState("a")?.decision)
    }

    @Test
    fun resetClearsSavedSessionsButKeepsCleaningHistory() = runTest {
        repository = RoomReviewRepository(database, FakeMediaRepository(listOf(media("a", 100))), UnconfinedTestDispatcher(testScheduler))
        val session = repository.startSession(ReviewSessionConfig())
        repository.recordDecision(session.id, ReviewDecision.KEEP)
        repository.completeSession(session.id)
        repository.resetReviewHistory()
        assertNull(repository.resumeLatestSession())
        assertEquals(0, database.reviewDao().reviewedKeys().size)
        assertEquals(1, database.reviewDao().observeHistory().first().size)
    }

    private class FakeMediaRepository(private val items: List<MediaItem>) : MediaRepository {
        override val syncState = MutableStateFlow(MediaSyncState(indexedItems = items.size))
        override fun observeMedia(query: MediaQuery): Flow<PagingData<MediaItem>> = flowOf(PagingData.empty())
        override fun observeAlbums(): Flow<List<Album>> = flowOf(emptyList())
        override fun observeMedia(key: String): Flow<MediaItem?> = flowOf(items.find { it.key == key })
        override suspend fun synchronize(forceFull: Boolean) = Unit
        override suspend fun media(query: MediaQuery, limit: Int?, offset: Int): List<MediaItem> = items
        override suspend fun media(key: String): MediaItem? = items.find { it.key == key }
        override suspend fun mediaByKeys(keys: List<String>): List<MediaItem> = keys.mapNotNull { key -> items.find { it.key == key } }
        override suspend fun rename(item: MediaItem, newDisplayName: String) = MediaOperationResult.Success
        override suspend fun setFavorite(item: MediaItem, favorite: Boolean) = MediaOperationResult.Success
        override suspend fun copyTo(item: MediaItem, destinationRelativePath: String) = MediaOperationResult.Success
        override suspend fun moveTo(item: MediaItem, destinationRelativePath: String) = MediaOperationResult.Success
        override suspend fun deleteDirect(item: MediaItem) = MediaOperationResult.Success
        override fun inferType(mimeType: String): MediaType = MediaType.PHOTO
    }

    private companion object {
        fun trash(id: String, sessionId: String, mediaKey: String, sizeBytes: Long): TrashEntity = TrashEntity(
            id = id, mediaKey = mediaKey, sessionId = sessionId, originalUri = "content://test/$mediaKey",
            originalVolume = "external_primary", originalMediaId = mediaKey.hashCode().toLong(),
            originalDisplayName = "$mediaKey.jpg", originalRelativePath = "DCIM/Camera/",
            storedFilePath = "/tmp/$id.jpg", mimeType = "image/jpeg", type = MediaType.PHOTO,
            sizeBytes = sizeBytes, width = 10, height = 10, durationMs = null, dateTakenMillis = null,
            sourceModifiedSeconds = 1, sourceIsFavorite = false, deletedAtMillis = 1L,
            expiresAtMillis = null, sha256 = "test-hash", state = TrashState.IN_BIN,
            restoredUri = null, lastError = null,
        )

        fun media(key: String, size: Long): MediaItem = MediaItem(
            key = key, id = key.hashCode().toLong(), volumeName = "external_primary", uri = Uri.parse("content://test/$key"),
            type = MediaType.PHOTO, displayName = "$key.jpg", mimeType = "image/jpeg", sizeBytes = size,
            dateAddedSeconds = key.first().code.toLong(), dateModifiedSeconds = 1, dateTakenMillis = null,
            width = 1000, height = 800, durationMs = null, orientation = 0, bucketId = 1,
            bucketKey = "bucket", bucketName = "Camera", relativePath = "DCIM/Camera/", isFavorite = false,
            latitude = null, longitude = null, generation = 1,
        )
    }
}
