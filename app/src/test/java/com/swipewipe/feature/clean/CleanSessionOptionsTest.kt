package com.swipewipe.feature.clean

import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReviewOrder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CleanSessionOptionsTest {
    @Test
    fun sourceOptionsMapToRepositoryFilter() {
        assertNull(CleanSessionOptions(source = CleanSource.ALL).toConfig().filter.type)
        assertEquals(MediaType.PHOTO, CleanSessionOptions(source = CleanSource.PHOTOS).toConfig().filter.type)
        assertEquals(MediaType.VIDEO, CleanSessionOptions(source = CleanSource.VIDEOS).toConfig().filter.type)
        val screenshots = CleanSessionOptions(source = CleanSource.SCREENSHOTS).toConfig().filter
        assertEquals(MediaCategory.SCREENSHOTS, screenshots.category)
        assertEquals(MediaType.PHOTO, screenshots.type)
    }

    @Test
    fun largeFilesHonorCustomThresholdWithoutSecondHiddenThreshold() {
        val filter = CleanSessionOptions(
            source = CleanSource.LARGE_FILES,
            minimumSizeMb = "50",
        ).toConfig().filter
        assertEquals(MediaCategory.ALL, filter.category)
        assertEquals(50L * 1024L * 1024L, filter.minimumSizeBytes)
    }

    @Test
    fun albumDatesUnreviewedAndOrderRoundTrip() {
        val zone = ZoneOffset.UTC
        val options = CleanSessionOptions(
            source = CleanSource.VIDEOS,
            albumKey = "external:42",
            startDate = "2025-01-02",
            endDate = "2025-02-03",
            unreviewedOnly = false,
            order = ReviewOrder.RANDOM,
        )
        val config = options.toConfig(zone)
        assertEquals("external:42", config.filter.bucketKey)
        assertEquals(LocalDate.of(2025, 1, 2).atStartOfDay(zone).toEpochSecond(), config.filter.startDateSeconds)
        assertEquals(
            LocalDate.of(2025, 2, 3).atTime(LocalTime.MAX).atZone(zone).toEpochSecond(),
            config.filter.endDateSeconds,
        )
        assertFalse(config.filter.unreviewedOnly)
        assertEquals(ReviewOrder.RANDOM, config.order)

        val restored = CleanSessionOptions.fromConfig(config, zone)
        assertEquals(options.source, restored.source)
        assertEquals(options.albumKey, restored.albumKey)
        assertEquals(options.startDate, restored.startDate)
        assertEquals(options.endDate, restored.endDate)
        assertEquals(options.order, restored.order)
    }

    @Test
    fun invalidDateIsRejectedBeforeRepositoryCall() {
        assertThrows(IllegalArgumentException::class.java) {
            CleanSessionOptions(startDate = "2026-02-31").toConfig()
        }
        assertThrows(IllegalArgumentException::class.java) {
            CleanSessionOptions(startDate = "2026-03-02", endDate = "2026-03-01").toConfig()
        }
    }
}
