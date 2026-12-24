package com.samluiz.gyst.android

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.SyncOutcome
import com.samluiz.gyst.logging.AppLogger
import com.samluiz.gyst.presentation.PersistentRuntimeCoordinator
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

class GoogleDriveAutoSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val googleSync = koin.getOrNull<GoogleAuthSyncService>() ?: return Result.success()
        val runtimeCoordinator = koin.getOrNull<PersistentRuntimeCoordinator>()
        return try {
            googleSync.initialize()
            val state = googleSync.state.value
            if (!state.isSignedIn || !state.autoSyncEnabled) {
                return Result.success()
            }
            val outcome =
                if (runtimeCoordinator != null) {
                    runtimeCoordinator.whileDatabaseIsQuiesced {
                        googleSync.syncIfAutoEnabled(forceCheckRemote = true)
                    }
                } else {
                    googleSync.syncIfAutoEnabled(forceCheckRemote = true)
                }
            AppLogger.i(TAG, "Background Google Drive auto-sync finished: $outcome")
            if (outcome == SyncOutcome.FAILED && runAttemptCount < MAX_RETRIES) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (error: Throwable) {
            AppLogger.e(TAG, "Background Google Drive auto-sync failed (${error::class.simpleName})")
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val TAG = "GoogleDriveAutoSyncWorker"
        private const val UNIQUE_PERIODIC_WORK_NAME = "gyst_google_drive_periodic_sync"
        private const val REPEAT_INTERVAL_HOURS = 6L
        private const val MAX_RETRIES = 2

        fun schedulePeriodicSync(context: Context) {
            val constraints =
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            val request =
                PeriodicWorkRequestBuilder<GoogleDriveAutoSyncWorker>(
                    REPEAT_INTERVAL_HOURS,
                    TimeUnit.HOURS,
                )
                    .setConstraints(constraints)
                    .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }
    }
}
