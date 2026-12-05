package com.swipewipe.core.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        MediaEntity::class,
        ReviewStateEntity::class,
        ReviewSessionEntity::class,
        ReviewQueueEntity::class,
        ReviewActionEntity::class,
        TrashEntity::class,
        AnalysisEntity::class,
        CleaningHistoryEntity::class,
        StorageEventEntity::class,
    ],
    version = 2,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
    ],
)
abstract class SwipeWipeDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao
    abstract fun reviewDao(): ReviewDao
    abstract fun trashDao(): TrashDao
    abstract fun analysisDao(): AnalysisDao
    abstract fun storageDao(): StorageDao
}
