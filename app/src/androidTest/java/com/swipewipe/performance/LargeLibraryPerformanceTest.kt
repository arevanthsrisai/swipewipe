package com.swipewipe.performance

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import com.swipewipe.core.database.MediaEntity
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.model.MediaType
import com.swipewipe.data.media.BuiltMediaQuery
import com.swipewipe.data.media.MediaQueryBuilder
import java.util.Locale
import kotlin.math.ceil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Reproducible Room/Paging 3 scalability coverage for docs/TESTING.md's 50,000-item check.
 *
 * This is intentionally a synthetic database benchmark. The content URIs are never opened: no
 * physical media files or MediaStore rows are created, so MediaStore OFFSET pagination, thumbnails,
 * decoding, and media-payload file I/O require separate device testing. Timings are diagnostics, with only broad
 * median watchdogs to catch pathological regressions without making a shared emulator flaky.
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class LargeLibraryPerformanceTest {
    private lateinit var context: Context
    private lateinit var database: SwipeWipeDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DATABASE_NAME)
        database = Room.databaseBuilder(context, SwipeWipeDatabase::class.java, DATABASE_NAME).build()
    }

    @After
    fun tearDown() {
        if (::database.isInitialized) database.close()
        if (::context.isInitialized) context.deleteDatabase(DATABASE_NAME)
    }

    @Test(timeout = 600_000)
    fun fiftyThousandSyntheticRows_pagingQueriesAndIncrementalSyncStayBounded(): Unit = runBlocking {
        Log.i(
            TAG,
            "Starting synthetic Room benchmark: rows=$LIBRARY_SIZE, pageSize=$PAGE_SIZE, " +
                "device=${Build.MANUFACTURER}/${Build.MODEL}, sdk=${Build.VERSION.SDK_INT}, " +
                "maxHeapBytes=${Runtime.getRuntime().maxMemory()}. No physical media is used.",
        )

        seedLibrary()
        assertEquals(LIBRARY_SIZE, database.mediaDao().observeCount().first())

        val newestFirst = MediaQueryBuilder.build(MediaQuery(), AppSettings())
        val searchAndNameSort = MediaQueryBuilder.build(
            MediaQuery(search = SEARCH_TERM, sort = MediaSort.NAME_ASCENDING),
            AppSettings(),
        )
        val boundedNameSort = MediaQueryBuilder.build(
            MediaQuery(sort = MediaSort.NAME_ASCENDING),
            AppSettings(),
            limit = PAGE_SIZE,
        )
        logQueryPlan("gallery/date-newest", newestFirst)
        logQueryPlan("search/name-sort", searchAndNameSort)
        logQueryPlan("bounded-name-sort", boundedNameSort)

        benchmarkPagedGallery(newestFirst)
        benchmarkSearchAndSort(searchAndNameSort, boundedNameSort)
        benchmarkAlbumAggregation()
        benchmarkSynchronizationQueriesAndWrites()

        Log.i(
            TAG,
            "PASS: 50,000-row synthetic Room/Paging benchmark completed. " +
                "This is not a physical-media, MediaStore, thumbnail, or decoding benchmark.",
        )
    }

    private suspend fun seedLibrary() {
        val started = System.nanoTime()
        var next = 0
        while (next < LIBRARY_SIZE) {
            val end = (next + INSERT_BATCH_SIZE).coerceAtMost(LIBRARY_SIZE)
            val batch = (next until end).map(::syntheticMedia)
            database.withTransaction { database.mediaDao().upsert(batch) }
            next = end
            if (next % PROGRESS_INTERVAL == 0 || next == LIBRARY_SIZE) {
                val elapsedMillis = elapsedMillis(started)
                Log.i(
                    TAG,
                    "Seed progress: $next/$LIBRARY_SIZE rows, elapsed=${"%.1f".format(elapsedMillis)}ms, " +
                        "throughput=${"%.0f".format(next * 1_000.0 / elapsedMillis)} rows/s",
                )
            }
        }
        assertEquals(LIBRARY_SIZE, database.mediaDao().observeCount().first())
    }

    private suspend fun benchmarkPagedGallery(query: BuiltMediaQuery) {
        mapOf<String, Int?>("top" to null, "middle" to 24_970, "end" to LIBRARY_SIZE - PAGE_SIZE)
            .forEach { (positionName, position) ->
                benchmark(
                    name = "paging/$positionName-refresh-60",
                    pathologicalMedianMillis = 3_000,
                    validate = { page ->
                        assertEquals(PAGE_SIZE, page.data.size)
                        assertOrdered(page.data, DATE_NEWEST, "paging/$positionName")
                    },
                ) {
                    loadRefreshPage(query, position)
                }
            }

        benchmark(
            name = "paging/20-page-forward-scroll-1200-rows",
            pathologicalMedianMillis = 15_000,
            validate = { items ->
                assertEquals(PAGE_SIZE * SCROLL_PAGE_COUNT, items.size)
                assertEquals(items.size, items.map { it.key }.toSet().size)
                assertOrdered(items, DATE_NEWEST, "paging/forward-scroll")
            },
        ) {
            loadForwardScroll(query)
        }
    }

    private suspend fun loadRefreshPage(
        query: BuiltMediaQuery,
        position: Int?,
    ): PagingSource.LoadResult.Page<Int, MediaEntity> {
        val source = database.mediaDao().paging(query.toSupportSQLiteQuery())
        return source.load(
            PagingSource.LoadParams.Refresh(
                key = position,
                loadSize = PAGE_SIZE,
                placeholdersEnabled = false,
            ),
        ).asPage()
    }

    private suspend fun loadForwardScroll(query: BuiltMediaQuery): List<MediaEntity> {
        val source = database.mediaDao().paging(query.toSupportSQLiteQuery())
        var page = source.load(
            PagingSource.LoadParams.Refresh(
                key = null,
                loadSize = PAGE_SIZE,
                placeholdersEnabled = false,
            ),
        ).asPage()
        val items = page.data.toMutableList()
        repeat(SCROLL_PAGE_COUNT - 1) {
            val nextKey = assertNotNullAndReturn(page.nextKey, "Forward scroll ended before 20 pages")
            page = source.load(
                PagingSource.LoadParams.Append(
                    key = nextKey,
                    loadSize = PAGE_SIZE,
                    placeholdersEnabled = false,
                ),
            ).asPage()
            assertEquals(PAGE_SIZE, page.data.size)
            items += page.data
        }
        return items
    }

    private suspend fun benchmarkSearchAndSort(
        searchAndNameSort: BuiltMediaQuery,
        boundedNameSort: BuiltMediaQuery,
    ) {
        val expectedSearchMatches = (0 until LIBRARY_SIZE).count { it % SEARCH_MATCH_INTERVAL == 0 }
        benchmark(
            name = "query/leading-wildcard-search-with-name-sort",
            pathologicalMedianMillis = 10_000,
            validate = { items ->
                assertEquals(expectedSearchMatches, items.size)
                assertTrue(items.all { it.displayName.contains(SEARCH_TERM, ignoreCase = true) })
                assertOrdered(items, NAME_ASCENDING, "search/name-sort")
            },
        ) {
            database.mediaDao().list(searchAndNameSort.toSupportSQLiteQuery())
        }

        benchmark(
            name = "query/bounded-case-insensitive-name-sort",
            pathologicalMedianMillis = 10_000,
            validate = { items ->
                assertEquals(PAGE_SIZE, items.size)
                assertOrdered(items, NAME_ASCENDING, "bounded-name-sort")
            },
        ) {
            database.mediaDao().list(boundedNameSort.toSupportSQLiteQuery())
        }

        val filtered = MediaQueryBuilder.build(
            MediaQuery(
                bucketKey = "synthetic-volume:3",
                startDateSeconds = BASE_DATE_SECONDS + 10_000,
                endDateSeconds = BASE_DATE_SECONDS + 40_000,
                minimumSizeBytes = 64L * 1024L * 1024L,
                sort = MediaSort.SIZE_LARGEST,
            ),
            AppSettings(),
            limit = PAGE_SIZE,
        )
        logQueryPlan("filtered-bucket-date-size", filtered)
        benchmark(
            name = "query/bucket-date-size-filter-60",
            pathologicalMedianMillis = 5_000,
            validate = { items ->
                assertEquals(PAGE_SIZE, items.size)
                assertTrue(
                    items.all {
                        it.bucketKey == "synthetic-volume:3" &&
                            it.dateAddedSeconds >= BASE_DATE_SECONDS + 10_000 &&
                            it.dateAddedSeconds <= BASE_DATE_SECONDS + 40_000 &&
                            it.sizeBytes >= 64L * 1024L * 1024L
                    },
                )
                assertOrdered(items, SIZE_LARGEST, "filtered-bucket-date-size")
            },
        ) {
            database.mediaDao().list(filtered.toSupportSQLiteQuery())
        }
    }

    private suspend fun benchmarkAlbumAggregation() {
        benchmark(
            name = "query/album-aggregation-and-cover-lookup",
            pathologicalMedianMillis = 10_000,
            validate = { albums ->
                assertEquals(BUCKET_COUNT, albums.size)
                assertEquals(LIBRARY_SIZE, albums.sumOf { it.itemCount })
                assertTrue(albums.all { it.coverUri != null })
                assertTrue(albums.zipWithNext().all { (a, b) -> a.lastModifiedSeconds >= b.lastModifiedSeconds })
            },
        ) {
            database.mediaDao().observeAlbums().first()
        }
    }

    private suspend fun benchmarkSynchronizationQueriesAndWrites() {
        benchmark(
            name = "sync/unchanged-generation-fingerprint-probe",
            pathologicalMedianMillis = 10_000,
            validate = { nonEmpty -> assertTrue(nonEmpty) },
        ) {
            database.mediaDao().fingerprints().isNotEmpty()
        }

        benchmark(
            name = "sync/full-fingerprint-snapshot-and-map-50000",
            pathologicalMedianMillis = 10_000,
            validate = { fingerprints -> assertEquals(LIBRARY_SIZE, fingerprints.size) },
        ) {
            database.mediaDao().fingerprints().associateBy { it.key }
        }

        val changedKeys = (0 until SYNC_CHANGED_COUNT).map(::syntheticKey)
        val changedOriginals = changedKeys.chunked(500).flatMap { database.mediaDao().getByKeys(it) }
        assertEquals(SYNC_CHANGED_COUNT, changedOriginals.size)
        val changed = changedOriginals.map {
            it.copy(
                dateModifiedSeconds = it.dateModifiedSeconds + 1,
                sizeBytes = it.sizeBytes + 1,
                generation = it.generation + 1,
            )
        }
        measureMutation(
            name = "sync/upsert-1000-changed-rows",
            pathologicalMillis = 30_000,
            warmup = { database.mediaDao().upsert(changedOriginals) },
        ) {
            database.mediaDao().upsert(changed)
        }

        val removedKeys = (LIBRARY_SIZE - SYNC_REMOVED_COUNT until LIBRARY_SIZE).map(::syntheticKey)
        measureMutation(
            name = "sync/delete-250-removed-rows",
            pathologicalMillis = 30_000,
            warmup = { database.mediaDao().deleteByKeys(listOf("synthetic-volume:missing")) },
        ) {
            database.mediaDao().deleteByKeys(removedKeys)
        }

        assertEquals(LIBRARY_SIZE - SYNC_REMOVED_COUNT, database.mediaDao().observeCount().first())
        changed.chunked(500).forEach { expectedBatch ->
            val actualByKey = database.mediaDao().getByKeys(expectedBatch.map { it.key }).associateBy { it.key }
            expectedBatch.forEach { expected ->
                val actual = actualByKey[expected.key]
                assertNotNull(actual)
                assertEquals(expected.dateModifiedSeconds, actual!!.dateModifiedSeconds)
                assertEquals(expected.sizeBytes, actual.sizeBytes)
                assertEquals(expected.generation, actual.generation)
            }
        }
        removedKeys.take(10).forEach { assertNull(database.mediaDao().get(it)) }
        val removedKeySet = removedKeys.toSet()
        assertFalse(database.mediaDao().fingerprints().any { it.key in removedKeySet })
    }

    private fun logQueryPlan(label: String, query: BuiltMediaQuery) {
        val explain = SimpleSQLiteQuery(
            "EXPLAIN QUERY PLAN ${query.sql}",
            query.bindArgs.toTypedArray(),
        )
        val details = mutableListOf<String>()
        database.openHelper.readableDatabase.query(explain).use { cursor ->
            while (cursor.moveToNext()) details += cursor.getString(cursor.columnCount - 1)
        }
        Log.i(TAG, "Query plan [$label]: ${details.joinToString(" | ")}")
    }

    private suspend fun <T> benchmark(
        name: String,
        pathologicalMedianMillis: Long,
        validate: (T) -> Unit,
        block: suspend () -> T,
    ) {
        validate(block()) // Warm caches and exercise the same correctness invariant before timing.
        val samples = mutableListOf<Long>()
        repeat(MEASURED_ITERATIONS) {
            val started = System.nanoTime()
            val result = block()
            samples += System.nanoTime() - started
            validate(result)
        }
        val sorted = samples.sorted()
        val median = sorted[sorted.size / 2]
        val p95 = sorted[(ceil(sorted.size * 0.95).toInt() - 1).coerceAtLeast(0)]
        val formattedSamples = samples.joinToString(",") { "%.1f".format(it / NANOS_PER_MILLI) }
        Log.i(
            TAG,
            "$name: warmup=1, iterations=${samples.size}, " +
                "p50=${"%.1f".format(median / NANOS_PER_MILLI)}ms, " +
                "p95=${"%.1f".format(p95 / NANOS_PER_MILLI)}ms, " +
                "max=${"%.1f".format(sorted.last() / NANOS_PER_MILLI)}ms, " +
                "samplesMs=[$formattedSamples]",
        )
        assertTrue(
            "$name median ${median / NANOS_PER_MILLI}ms exceeded the deliberately broad " +
                "$pathologicalMedianMillis ms pathological-regression watchdog",
            median <= pathologicalMedianMillis * NANOS_PER_MILLI,
        )
    }

    private suspend fun measureMutation(
        name: String,
        pathologicalMillis: Long,
        warmup: suspend () -> Unit,
        block: suspend () -> Unit,
    ) {
        warmup()
        val started = System.nanoTime()
        block()
        val elapsed = System.nanoTime() - started
        Log.i(TAG, "$name: warmup=1, measured=${"%.1f".format(elapsed / NANOS_PER_MILLI)}ms")
        assertTrue(
            "$name elapsed ${elapsed / NANOS_PER_MILLI}ms exceeded the deliberately broad " +
                "$pathologicalMillis ms pathological-regression watchdog",
            elapsed <= pathologicalMillis * NANOS_PER_MILLI,
        )
    }

    private companion object {
        const val TAG = "SwipeWipePerf"
        const val DATABASE_NAME = "swipewipe-large-library-performance.db"
        const val LIBRARY_SIZE = 50_000
        const val PAGE_SIZE = 60
        const val SCROLL_PAGE_COUNT = 20
        const val INSERT_BATCH_SIZE = 500
        const val PROGRESS_INTERVAL = 10_000
        const val MEASURED_ITERATIONS = 5
        const val BUCKET_COUNT = 40
        const val SEARCH_MATCH_INTERVAL = 997
        const val SEARCH_TERM = "holiday search beacon"
        const val BASE_DATE_SECONDS = 1_700_000_000L
        const val SYNC_CHANGED_COUNT = 1_000
        const val SYNC_REMOVED_COUNT = 250
        const val NANOS_PER_MILLI = 1_000_000.0

        val DATE_NEWEST = compareByDescending<MediaEntity> { it.dateAddedSeconds }
            .thenByDescending { it.key }
        val NAME_ASCENDING = compareBy<MediaEntity, String>(String.CASE_INSENSITIVE_ORDER) { it.displayName }
            .thenBy { it.key }
        val SIZE_LARGEST = compareByDescending<MediaEntity> { it.sizeBytes }
            .thenByDescending { it.key }

        fun syntheticKey(index: Int): String = "synthetic-volume:$index"

        fun syntheticMedia(index: Int): MediaEntity {
            val isVideo = index % 5 == 0
            val bucketId = index % BUCKET_COUNT
            val relativePath = when (index % 7) {
                0 -> "DCIM/Camera/"
                1 -> "Pictures/Screenshots/"
                2 -> "Download/"
                3 -> "Movies/ScreenRecords/"
                4 -> "WhatsApp/Media/"
                else -> "Pictures/Synthetic/"
            }
            val extension = if (isVideo) "mp4" else "jpg"
            val displayName = if (index % SEARCH_MATCH_INTERVAL == 0) {
                "Holiday Search Beacon ${String.format(Locale.ROOT, "%05d", index)}.$extension"
            } else {
                "${if (isVideo) "Video" else "Photo"} " +
                    "${String.format(Locale.ROOT, "%05d", index)}.$extension"
            }
            val dateOffset = (index * 7_919L) % LIBRARY_SIZE
            return MediaEntity(
                key = syntheticKey(index),
                id = index.toLong(),
                volumeName = "synthetic-volume",
                uri = "content://synthetic/media/$index",
                type = if (isVideo) MediaType.VIDEO else MediaType.PHOTO,
                displayName = displayName,
                mimeType = if (isVideo) "video/mp4" else "image/jpeg",
                sizeBytes = 1_024L + ((index * 31L) % 250_000L) * 1_024L,
                dateAddedSeconds = BASE_DATE_SECONDS + dateOffset,
                dateModifiedSeconds = BASE_DATE_SECONDS + index,
                dateTakenMillis = (BASE_DATE_SECONDS + dateOffset) * 1_000,
                width = if (isVideo) 1_920 else 4_032,
                height = if (isVideo) 1_080 else 3_024,
                durationMs = if (isVideo) 1_000L + index else null,
                orientation = 0,
                bucketId = bucketId.toLong(),
                bucketKey = syntheticKey(bucketId),
                bucketName = "Synthetic bucket $bucketId",
                relativePath = relativePath,
                isFavorite = index % 10 == 0,
                latitude = null,
                longitude = null,
                generation = 7,
            )
        }

        fun elapsedMillis(startedNanos: Long): Double =
            (System.nanoTime() - startedNanos) / NANOS_PER_MILLI
    }
}

private fun <K : Any, V : Any> PagingSource.LoadResult<K, V>.asPage(): PagingSource.LoadResult.Page<K, V> =
    this as? PagingSource.LoadResult.Page
        ?: error("Expected a page with 60 rows, but Room returned ${this::class.java.simpleName}: $this")

private fun <T> assertNotNullAndReturn(value: T?, message: String): T {
    assertNotNull(message, value)
    return value!!
}

private fun <T> assertOrdered(items: List<T>, comparator: Comparator<T>, label: String) {
    items.zipWithNext().forEachIndexed { index, (first, second) ->
        assertTrue("$label is out of order at row $index", comparator.compare(first, second) <= 0)
    }
}
