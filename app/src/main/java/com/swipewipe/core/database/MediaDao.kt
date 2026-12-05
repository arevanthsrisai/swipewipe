package com.swipewipe.core.database

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {
    @Upsert
    suspend fun upsert(items: List<MediaEntity>)

    @Query("DELETE FROM media WHERE `key` IN (:keys)")
    suspend fun deleteByKeys(keys: List<String>)

    @Query("DELETE FROM media")
    suspend fun clear()

    @Query("SELECT `key`, dateModifiedSeconds, sizeBytes, generation FROM media")
    suspend fun fingerprints(): List<MediaFingerprint>

    @Query("SELECT EXISTS(SELECT 1 FROM media LIMIT 1)")
    suspend fun hasFingerprints(): Boolean

    @RawQuery(observedEntities = [MediaEntity::class])
    fun paging(query: SupportSQLiteQuery): PagingSource<Int, MediaEntity>

    @RawQuery(observedEntities = [MediaEntity::class])
    suspend fun list(query: SupportSQLiteQuery): List<MediaEntity>

    @Query("SELECT * FROM media WHERE `key` = :key")
    suspend fun get(key: String): MediaEntity?

    @Query("SELECT * FROM media WHERE `key` = :key")
    fun observe(key: String): Flow<MediaEntity?>

    @Query("SELECT * FROM media WHERE `key` IN (:keys)")
    suspend fun getByKeys(keys: List<String>): List<MediaEntity>

    @Query("SELECT COUNT(*) FROM media")
    fun observeCount(): Flow<Int>

    @Query("""
        SELECT m.bucketKey, m.bucketId, m.volumeName, m.bucketName, m.relativePath,
            COUNT(*) AS itemCount, SUM(m.sizeBytes) AS totalBytes,
            (SELECT newer.uri FROM media newer WHERE newer.bucketKey = m.bucketKey
                ORDER BY newer.dateAddedSeconds DESC LIMIT 1) AS coverUri,
            MAX(m.dateModifiedSeconds) AS lastModifiedSeconds
        FROM media m
        GROUP BY m.bucketKey
        ORDER BY lastModifiedSeconds DESC
    """)
    fun observeAlbums(): Flow<List<AlbumRow>>

    @Query("SELECT COALESCE(SUM(CASE WHEN type = 'PHOTO' THEN sizeBytes ELSE 0 END), 0) AS photoBytes, COALESCE(SUM(CASE WHEN type = 'VIDEO' THEN sizeBytes ELSE 0 END), 0) AS videoBytes FROM media")
    fun observeStorage(): Flow<MediaStorageRow>
}
