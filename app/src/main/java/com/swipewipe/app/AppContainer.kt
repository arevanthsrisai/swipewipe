package com.swipewipe.app

import android.content.Context
import androidx.room.Room
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.datastore.SettingsDataStore
import com.swipewipe.data.analysis.LocalAnalysisRepository
import com.swipewipe.data.media.MediaStoreMediaRepository
import com.swipewipe.data.review.RoomReviewRepository
import com.swipewipe.data.storage.RoomStorageRepository
import com.swipewipe.data.trash.AppTrashRepository
import com.swipewipe.domain.repository.AnalysisRepository
import com.swipewipe.domain.repository.MediaRepository
import com.swipewipe.domain.repository.ReviewRepository
import com.swipewipe.domain.repository.SettingsRepository
import com.swipewipe.domain.repository.StorageRepository
import com.swipewipe.domain.repository.TrashRepository

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: SwipeWipeDatabase = Room.databaseBuilder(
        appContext,
        SwipeWipeDatabase::class.java,
        "swipewipe.db",
    ).build()

    val settingsRepository: SettingsRepository = SettingsDataStore(appContext)
    val mediaRepository: MediaRepository = MediaStoreMediaRepository(appContext, database, settingsRepository)
    val reviewRepository: ReviewRepository = RoomReviewRepository(database, mediaRepository)
    val trashRepository: TrashRepository = AppTrashRepository(appContext, database, settingsRepository)
    val analysisRepository: AnalysisRepository = LocalAnalysisRepository(appContext, database, mediaRepository)
    val storageRepository: StorageRepository = RoomStorageRepository(database, mediaRepository)
}
