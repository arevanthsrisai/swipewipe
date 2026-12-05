package com.swipewipe.feature.clean

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import com.swipewipe.core.model.MediaOperationResult
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.model.ReviewOrder
import com.swipewipe.core.model.ReviewSessionConfig
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    private val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CleanViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var calls: MutableList<String>
    private lateinit var mediaRepository: FakeMediaRepository
    private lateinit var reviewRepository: FakeReviewRepository
    private lateinit var trashRepository: FakeTrashRepository
    private lateinit var viewModel: CleanViewModel

    @Before
    fun setUp() {
        calls = mutableListOf()
        val media = listOf(cleanTestMedia(1), cleanTestMedia(2), cleanTestMedia(3), cleanTestMedia(4))
        mediaRepository = FakeMediaRepository(media, calls)
        reviewRepository = FakeReviewRepository(media, calls)
        trashRepository = FakeTrashRepository(calls)
        viewModel = CleanViewModel(mediaRepository, reviewRepository, trashRepository, FakeSettingsRepository())
    }

    @Test
    fun resumesSessionAndKeepsThreeUpcomingCards() = runTest {
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals("session-1", state.progress?.session?.id)
        assertEquals("external:1", state.progress?.current?.key)
        assertEquals(listOf("external:2", "external:3", "external:4"), state.progress?.upcoming?.map { it.key })
        assertEquals(4, state.progress?.remaining)
        assertTrue(state.actionsEnabled)
    }

    @Test
    fun startSessionUsesRealConfigAndOrder() = runTest {
        advanceUntilIdle()
        val config = ReviewSessionConfig(order = ReviewOrder.LARGEST_FIRST, randomSeed = 42L)
        viewModel.startSession(config)
        advanceUntilIdle()
        assertTrue(calls.contains("review:start"))
        assertEquals(ReviewOrder.LARGEST_FIRST, viewModel.uiState.value.progress?.session?.config?.order)
        assertEquals(42L, viewModel.uiState.value.progress?.session?.config?.randomSeed)
    }

    @Test
    fun keepSkipAndFavoriteRecordExpectedDecisions() = runTest {
        advanceUntilIdle()
        viewModel.keep()
        advanceUntilIdle()
        viewModel.skip()
        advanceUntilIdle()
        viewModel.favorite()
        advanceUntilIdle()

        assertTrue(calls.contains("review:record:KEEP:null"))
        assertTrue(calls.contains("review:record:SKIP:null"))
        assertTrue(calls.contains("review:record:FAVORITE:null"))
        assertTrue(calls.contains("media:favorite:true"))
        assertEquals(3, viewModel.uiState.value.progress?.session?.currentPosition)
    }

    @Test
    fun deleteSecuresRecoverableCopyBeforeRecording() = runTest {
        advanceUntilIdle()
        viewModel.delete()
        advanceUntilIdle()

        val stage = calls.indexOf("trash:stage")
        val secure = calls.indexOf("trash:secure")
        val record = calls.indexOf("review:record:DELETE:trash-1")
        assertTrue(stage >= 0)
        assertTrue(secure > stage)
        assertTrue(record > secure)
        assertNull(viewModel.uiState.value.pendingDeletion)
        assertEquals("external:2", viewModel.uiState.value.progress?.current?.key)
        assertEquals(1_048_576L, viewModel.uiState.value.progress?.session?.markedBytes)
    }

    @Test
    fun secureCopyFailureDoesNotAdvanceAndCanRetry() = runTest {
        advanceUntilIdle()
        trashRepository.secureError = IOException("copy verification failed")
        viewModel.delete()
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.progress?.session?.currentPosition)
        assertFalse(calls.any { it.startsWith("review:record:DELETE") })
        assertNotNull(viewModel.uiState.value.pendingDeletion)
        assertTrue(viewModel.uiState.value.errorMessage.orEmpty().contains("Deletion is not complete"))

        trashRepository.secureError = null
        viewModel.retryPendingDeletion()
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.progress?.session?.currentPosition)
        assertTrue(calls.contains("review:record:DELETE:trash-1"))
    }

    @Test
    fun deniedDeletionConsentCancelsStagingWithoutRecording() = runTest {
        advanceUntilIdle()
        trashRepository.consentIntentSender = testIntentSender()
        viewModel.delete()
        advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.consentRequest)

        viewModel.onConsentResult(false)
        advanceUntilIdle()
        assertTrue(calls.contains("trash:complete:false"))
        assertFalse(calls.any { it.startsWith("review:record:DELETE") })
        assertEquals(0, viewModel.uiState.value.progress?.session?.currentPosition)
        assertNull(viewModel.uiState.value.pendingDeletion)
        assertTrue(viewModel.uiState.value.noticeMessage.orEmpty().contains("original remains safe"))
    }

    @Test
    fun approvedDeletionConsentCompletesRemovalBeforeRecording() = runTest {
        advanceUntilIdle()
        trashRepository.consentIntentSender = testIntentSender()
        viewModel.delete()
        advanceUntilIdle()
        viewModel.onConsentResult(true)
        advanceUntilIdle()

        val complete = calls.indexOf("trash:complete:true")
        val record = calls.indexOf("review:record:DELETE:trash-1")
        assertTrue(complete >= 0)
        assertTrue(record > complete)
        assertEquals(1, viewModel.uiState.value.progress?.session?.currentPosition)
    }

    @Test
    fun undoDeleteRestoresTrashAndSynchronizesMedia() = runTest {
        advanceUntilIdle()
        viewModel.delete()
        advanceUntilIdle()
        viewModel.undo()
        advanceUntilIdle()

        val undo = calls.lastIndexOf("review:undo")
        val restore = calls.indexOf("trash:restore:trash-1")
        assertTrue(undo > restore)
        assertEquals(1, mediaRepository.synchronizeCount)
        assertEquals(0, viewModel.uiState.value.progress?.session?.currentPosition)
        assertNull(viewModel.uiState.value.pendingRecovery)
    }

    @Test
    fun undoFavoriteRestoresPreviousFavoriteState() = runTest {
        advanceUntilIdle()
        viewModel.favorite()
        advanceUntilIdle()
        viewModel.undo()
        advanceUntilIdle()

        assertEquals(listOf("media:favorite:true", "media:favorite:false"), calls.filter { it.startsWith("media:favorite") })
        assertEquals(0, viewModel.uiState.value.progress?.session?.currentPosition)
        assertNull(viewModel.uiState.value.pendingFavorite)
    }

    @Test
    fun favoriteFailureDoesNotAdvance() = runTest {
        advanceUntilIdle()
        mediaRepository.favoriteResult = MediaOperationResult.Failure("not allowed")
        viewModel.favorite()
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.progress?.session?.currentPosition)
        assertFalse(calls.any { it.startsWith("review:record:FAVORITE") })
        assertNotNull(viewModel.uiState.value.pendingFavorite)
        assertTrue(viewModel.uiState.value.errorMessage.orEmpty().contains("review did not advance"))
    }

    @Test
    fun deniedFavoriteConsentLeavesItemSelected() = runTest {
        advanceUntilIdle()
        mediaRepository.favoriteResult = MediaOperationResult.NeedsConsent(testIntentSender())
        viewModel.favorite()
        advanceUntilIdle()
        viewModel.onConsentResult(false)
        advanceUntilIdle()

        assertFalse(calls.any { it.startsWith("review:record:FAVORITE") })
        assertEquals(0, viewModel.uiState.value.progress?.session?.currentPosition)
        assertNull(viewModel.uiState.value.pendingFavorite)
        assertTrue(viewModel.uiState.value.actionsEnabled)
    }

    @Test
    fun endOfSessionPublishesEverySummaryField() = runTest {
        advanceUntilIdle()
        viewModel.delete()
        advanceUntilIdle()
        viewModel.keep()
        advanceUntilIdle()
        viewModel.favorite()
        advanceUntilIdle()
        viewModel.keep()
        advanceUntilIdle()

        val summary = viewModel.uiState.value.summary
        assertNotNull(summary)
        assertEquals("session-1", summary?.sessionId)
        assertEquals(4, summary?.reviewed)
        assertEquals(2, summary?.keptPhotos)
        assertEquals(0, summary?.keptVideos)
        assertEquals(1, summary?.deletedPhotos)
        assertEquals(0, summary?.deletedVideos)
        assertEquals(1, summary?.favoritesAdded)
        assertEquals(1_048_576L, summary?.markedBytes)
        assertEquals(0L, summary?.actualReclaimedBytes)
        assertEquals(65_000L, summary?.elapsedMillis)
    }

    @Test
    fun videoDeleteCountsAsVideoInSummary() = runTest {
        val video = cleanTestMedia(8, MediaType.VIDEO)
        calls = mutableListOf()
        mediaRepository = FakeMediaRepository(listOf(video), calls)
        reviewRepository = FakeReviewRepository(listOf(video), calls)
        trashRepository = FakeTrashRepository(calls)
        viewModel = CleanViewModel(mediaRepository, reviewRepository, trashRepository, FakeSettingsRepository())
        advanceUntilIdle()
        viewModel.delete()
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.summary?.deletedVideos)
        assertEquals(0, viewModel.uiState.value.summary?.deletedPhotos)
    }

    @Test
    fun emptySourceDoesNotFabricateMediaOrSummary() = runTest {
        calls = mutableListOf()
        mediaRepository = FakeMediaRepository(emptyList(), calls)
        reviewRepository = FakeReviewRepository(emptyList(), calls)
        trashRepository = FakeTrashRepository(calls)
        viewModel = CleanViewModel(mediaRepository, reviewRepository, trashRepository, FakeSettingsRepository())
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.progress?.session?.totalItems)
        assertNull(viewModel.uiState.value.progress?.current)
        assertNull(viewModel.uiState.value.summary)
        assertFalse(viewModel.uiState.value.actionsEnabled)
    }

    @Test
    fun decisionFailureAfterSecuringKeepsRetryableTrashWork() = runTest {
        advanceUntilIdle()
        reviewRepository.recordError = IOException("database unavailable")
        viewModel.delete()
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.progress?.session?.currentPosition)
        assertNotNull(viewModel.uiState.value.pendingDeletion)
        assertEquals(1, calls.count { it == "trash:stage" })

        reviewRepository.recordError = null
        viewModel.retryPendingDeletion()
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.progress?.session?.currentPosition)
        assertEquals(1, calls.count { it == "trash:stage" })
        assertNull(viewModel.uiState.value.pendingDeletion)
    }

    @Test
    fun syncFailureAfterRestoreDoesNotRetryCompletedRestore() = runTest {
        advanceUntilIdle()
        viewModel.delete()
        advanceUntilIdle()
        mediaRepository.synchronizeError = IOException("provider offline")
        viewModel.undo()
        advanceUntilIdle()

        assertEquals(1, calls.count { it == "trash:restore:trash-1" })
        assertNull(viewModel.uiState.value.pendingRecovery)
        assertTrue(viewModel.uiState.value.errorMessage.orEmpty().contains("restored safely"))
    }

    @Test
    fun cancellingConsentRestoresStagedItemWithoutRecording() = runTest {
        advanceUntilIdle()
        trashRepository.consentIntentSender = testIntentSender()
        viewModel.delete()
        advanceUntilIdle()
        viewModel.cancelPendingDeletion()
        advanceUntilIdle()

        assertTrue(calls.contains("trash:restore:trash-1"))
        assertFalse(calls.any { it.startsWith("review:record:DELETE") })
        assertNull(viewModel.uiState.value.pendingDeletion)
        assertEquals(0, viewModel.uiState.value.progress?.session?.currentPosition)
    }

    private fun testIntentSender() = PendingIntent.getBroadcast(
        RuntimeEnvironment.getApplication(),
        77,
        Intent("com.swipewipe.test.CONSENT"),
        PendingIntent.FLAG_IMMUTABLE,
    ).intentSender
}
