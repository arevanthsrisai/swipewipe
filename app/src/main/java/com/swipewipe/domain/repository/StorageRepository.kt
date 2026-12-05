package com.swipewipe.domain.repository

import com.swipewipe.core.model.StorageSnapshot
import kotlinx.coroutines.flow.Flow

interface StorageRepository {
    fun observeStorage(): Flow<StorageSnapshot>
}
