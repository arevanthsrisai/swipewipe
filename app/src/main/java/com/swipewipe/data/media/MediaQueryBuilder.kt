package com.swipewipe.data.media

import androidx.sqlite.db.SimpleSQLiteQuery
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaSort
import java.util.concurrent.TimeUnit

internal data class BuiltMediaQuery(
    val sql: String,
    val bindArgs: List<Any>,
) {
    fun toSupportSQLiteQuery(): SimpleSQLiteQuery = SimpleSQLiteQuery(sql, bindArgs.toTypedArray())
}

internal object MediaQueryBuilder {
    fun build(
        query: MediaQuery,
        settings: AppSettings,
        limit: Int? = null,
        offset: Int = 0,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
    ): BuiltMediaQuery {
        val where = mutableListOf("1 = 1")
        val args = mutableListOf<Any>()
        query.type?.let {
            where += "type = ?"
            args += it.name
        }
        query.bucketKey?.let {
            where += "bucketKey = ?"
            args += it
        }
        if (query.search.isNotBlank()) {
            where += "displayName LIKE ? ESCAPE '\\' COLLATE NOCASE"
            args += "%${query.search.escapeLike()}%"
        }
        query.startDateSeconds?.let {
            where += "dateAddedSeconds >= ?"
            args += it
        }
        query.endDateSeconds?.let {
            where += "dateAddedSeconds <= ?"
            args += it
        }
        query.minimumSizeBytes?.let {
            where += "sizeBytes >= ?"
            args += it
        }
        settings.excludedAlbumKeys.takeIf { it.isNotEmpty() }?.let { excluded ->
            where += "bucketKey NOT IN (${excluded.joinToString(",") { "?" }})"
            args.addAll(excluded.sorted())
        }

        when (query.category) {
            MediaCategory.ALL -> Unit
            MediaCategory.CAMERA -> where += "(lower(relativePath) LIKE 'dcim/camera/%' OR lower(bucketName) = 'camera')"
            MediaCategory.SCREENSHOTS -> where += "(lower(relativePath) LIKE '%screenshot%' OR lower(displayName) LIKE '%screenshot%')"
            MediaCategory.DOWNLOADS -> where += "lower(relativePath) LIKE '%download/%'"
            MediaCategory.SCREEN_RECORDINGS -> where += "(lower(relativePath) LIKE '%screenrecord%' OR lower(displayName) LIKE '%screen_record%' OR lower(displayName) LIKE '%screen-record%')"
            MediaCategory.MESSAGING -> where += "(lower(relativePath) LIKE '%whatsapp%' OR lower(relativePath) LIKE '%telegram%' OR lower(relativePath) LIKE '%signal%' OR lower(relativePath) LIKE '%messenger%')"
            MediaCategory.FAVORITES -> where += "isFavorite = 1"
            MediaCategory.RECENT -> {
                where += "dateAddedSeconds >= ?"
                args += nowSeconds - TimeUnit.DAYS.toSeconds(7)
            }
            MediaCategory.LARGE_FILES -> {
                where += "sizeBytes >= ?"
                args += 50L * 1024L * 1024L
            }
            MediaCategory.UNREVIEWED -> where += unreviewedClause
        }
        if (!query.includeReviewed && query.category != MediaCategory.UNREVIEWED) where += unreviewedClause

        val orderBy = when (query.sort) {
            MediaSort.DATE_NEWEST -> "dateAddedSeconds DESC, `key` DESC"
            MediaSort.DATE_OLDEST -> "dateAddedSeconds ASC, `key` ASC"
            MediaSort.NAME_ASCENDING -> "displayName COLLATE NOCASE ASC, `key` ASC"
            MediaSort.NAME_DESCENDING -> "displayName COLLATE NOCASE DESC, `key` DESC"
            MediaSort.SIZE_LARGEST -> "sizeBytes DESC, `key` DESC"
            MediaSort.SIZE_SMALLEST -> "sizeBytes ASC, `key` ASC"
            MediaSort.DURATION_LONGEST -> "COALESCE(durationMs, 0) DESC, `key` DESC"
            MediaSort.MEDIA_TYPE -> "type ASC, dateAddedSeconds DESC, `key` DESC"
        }
        val limitClause = limit?.let {
            require(it > 0) { "Limit must be positive" }
            require(offset >= 0) { "Offset cannot be negative" }
            args += it
            args += offset
            " LIMIT ? OFFSET ?"
        }.orEmpty()
        return BuiltMediaQuery(
            "SELECT * FROM media WHERE ${where.joinToString(" AND ")} ORDER BY $orderBy$limitClause",
            args,
        )
    }

    private const val unreviewedClause = "NOT EXISTS (SELECT 1 FROM review_state rs WHERE rs.mediaKey = media.`key` AND rs.sourceModifiedSeconds = media.dateModifiedSeconds AND rs.sourceSizeBytes = media.sizeBytes)"

    private fun String.escapeLike(): String = buildString(length) {
        this@escapeLike.forEach { character ->
            if (character == '\\' || character == '%' || character == '_') append('\\')
            append(character)
        }
    }
}
