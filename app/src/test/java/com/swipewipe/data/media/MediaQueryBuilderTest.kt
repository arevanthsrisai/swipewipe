package com.swipewipe.data.media

import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaQueryBuilderTest {
    @Test
    fun searchIsEscapedAndBound() {
        val query = MediaQueryBuilder.build(
            MediaQuery(search = "100%_\\", sort = MediaSort.NAME_ASCENDING),
            AppSettings(),
        )
        assertTrue(query.sql.contains("LIKE ? ESCAPE"))
        assertEquals("%100\\%\\_\\\\%", query.bindArgs[0])
        assertTrue(query.sql.contains("displayName COLLATE NOCASE ASC"))
    }

    @Test
    fun unreviewedIncludesChangedMediaButNotSkippedDecisions() {
        val query = MediaQueryBuilder.build(
            MediaQuery(category = MediaCategory.UNREVIEWED, includeReviewed = false),
            AppSettings(),
        )
        assertTrue(query.sql.contains("NOT EXISTS"))
        assertTrue(query.sql.contains("rs.sourceModifiedSeconds = media.dateModifiedSeconds"))
        assertFalse(query.sql.contains("decision = 'SKIP'"))
    }

    @Test
    fun excludedAlbumsAreHiddenButProtectedAlbumsRemainVisible() {
        val query = MediaQueryBuilder.build(
            MediaQuery(),
            AppSettings(excludedAlbumKeys = setOf("hidden"), protectedAlbumKeys = setOf("protected")),
        )
        assertTrue(query.sql.contains("bucketKey NOT IN"))
        assertEquals(listOf("hidden"), query.bindArgs.toList())
        assertFalse(query.sql.contains("protected"))
    }

    @Test
    fun largeFilesAndPaginationUseBoundArguments() {
        val query = MediaQueryBuilder.build(
            MediaQuery(type = MediaType.VIDEO, category = MediaCategory.LARGE_FILES),
            AppSettings(),
            limit = 50,
            offset = 100,
        )
        assertEquals(MediaType.VIDEO.name, query.bindArgs[0])
        assertEquals(50L * 1024L * 1024L, query.bindArgs[1])
        assertEquals(50, query.bindArgs[2])
        assertEquals(100, query.bindArgs[3])
        assertTrue(query.sql.endsWith("LIMIT ? OFFSET ?"))
    }
}
