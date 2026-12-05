package com.swipewipe.app

import android.app.Application
import com.swipewipe.data.trash.RecycleBinScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SwipeWipeApplication : Application() {
    lateinit var container: AppContainer
        private set
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        RecycleBinScheduler.schedule(this)
        applicationScope.launch {
            runCatching { container.trashRepository.reconcileInterruptedOperations() }
            container.mediaRepository.synchronize()
        }
    }
}
