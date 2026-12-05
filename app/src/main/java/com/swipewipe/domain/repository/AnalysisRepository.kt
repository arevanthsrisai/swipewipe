package com.swipewipe.domain.repository

import com.swipewipe.core.model.AnalysisProgress
import com.swipewipe.core.model.DuplicateGroup
import com.swipewipe.core.model.SmartCategory
import kotlinx.coroutines.flow.Flow

interface AnalysisRepository {
    val progress: Flow<AnalysisProgress>
    fun observeGroups(category: SmartCategory): Flow<List<DuplicateGroup>>
    suspend fun analyzeLibrary()
}
