package io.alexis900.neolists

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import io.alexis900.neolists.core.domain.SyncRepository
import io.alexis900.neolists.core.sync.TaskNotifications
import javax.inject.Inject

@HiltAndroidApp
class NeoListApp : Application(), Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var syncRepository: SyncRepository

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        syncRepository.scheduleBackgroundSync()
        TaskNotifications.ensureChannel(this)
    }
}
