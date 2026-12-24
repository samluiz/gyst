package com.samluiz.gyst.android

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.samluiz.gyst.android.widget.GystWidgetSnapshotStore
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.GoogleSheetsSyncService
import com.samluiz.gyst.logging.AppLogger
import com.samluiz.gyst.presentation.PersistentRuntimeCoordinator
import org.koin.core.context.GlobalContext
import java.util.Locale
import java.util.concurrent.TimeUnit

class OpenFinanceSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val openFinance = koin.getOrNull<OpenFinanceSyncService>() ?: return Result.success()
        return try {
            openFinance.initialize()
            val currentState = openFinance.state.value
            if (!currentState.config.isConfigured || !currentState.config.liveAutoSyncEnabled) {
                return Result.success()
            }

            val revisionBefore = openFinance.importRevision.value
            val mode = inputData.getString(KEY_SYNC_MODE) ?: MODE_PERIODIC
            if (mode == MODE_REALTIME_TRIGGER) {
                openFinance.syncNow(
                    forceRefreshUpstream = false,
                    fullHistory = false,
                    silent = true,
                )
            } else {
                openFinance.syncIfLiveEnabled(minIntervalSeconds = MIN_BACKGROUND_INTERVAL_SECONDS)
            }

            if (openFinance.importRevision.value > revisionBefore) {
                val sheets = koin.getOrNull<GoogleSheetsSyncService>()
                if (sheets != null) {
                    sheets.initialize()
                    if (sheets.state.value.autoSyncEnabled) {
                        val settings = koin.getOrNull<SettingsRepository>()
                        val storedLang = settings?.getString("app.language") ?: "system"
                        val languageCode =
                            if (storedLang == "system") {
                                Locale.getDefault().language
                            } else {
                                storedLang
                            }
                        sheets.syncNow(languageCode = languageCode, interactive = false)
                    }
                }
                val googleSync = koin.getOrNull<GoogleAuthSyncService>()
                if (googleSync != null) {
                    runCatching {
                        googleSync.initialize()
                        val state = googleSync.state.value
                        if (state.isSignedIn && state.autoSyncEnabled) {
                            val runtimeCoordinator = koin.getOrNull<PersistentRuntimeCoordinator>()
                            if (runtimeCoordinator != null) {
                                runtimeCoordinator.whileDatabaseIsQuiesced {
                                    googleSync.syncIfAutoEnabled(forceCheckRemote = false)
                                }
                            } else {
                                googleSync.syncIfAutoEnabled(forceCheckRemote = false)
                            }
                        }
                    }.onFailure { error ->
                        AppLogger.w(TAG, "Post-OpenFinance Drive auto-sync failed (${error::class.simpleName})")
                    }
                }
            }
            runCatching { GystWidgetSnapshotStore.refreshFromKoin(applicationContext, koin) }
            Result.success()
        } catch (error: Throwable) {
            AppLogger.e(TAG, "Background Open Finance sync failed (${error::class.simpleName})")
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val TAG = "OpenFinanceSyncWorker"
        private const val UNIQUE_PERIODIC_WORK_NAME = "gyst_open_finance_periodic_sync"
        private const val UNIQUE_REALTIME_WORK_NAME = "gyst_open_finance_realtime_sync"
        private const val KEY_SYNC_MODE = "sync_mode"
        private const val MODE_PERIODIC = "periodic"
        private const val MODE_REALTIME_TRIGGER = "realtime_trigger"
        private const val REPEAT_INTERVAL_MINUTES = 15L
        private const val MIN_BACKGROUND_INTERVAL_SECONDS = 300L
        private const val REALTIME_PULL_DELAY_SECONDS = 45L
        private const val MAX_RETRIES = 2

        fun schedulePeriodicSync(context: Context) {
            val constraints =
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            val request =
                PeriodicWorkRequestBuilder<OpenFinanceSyncWorker>(
                    REPEAT_INTERVAL_MINUTES,
                    TimeUnit.MINUTES,
                )
                    .setConstraints(constraints)
                    .setInputData(Data.Builder().putString(KEY_SYNC_MODE, MODE_PERIODIC).build())
                    .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun enqueueRealtimeSync(context: Context) {
            val constraints =
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            val request =
                OneTimeWorkRequestBuilder<OpenFinanceSyncWorker>()
                    .setConstraints(constraints)
                    .setInitialDelay(REALTIME_PULL_DELAY_SECONDS, TimeUnit.SECONDS)
                    .setInputData(Data.Builder().putString(KEY_SYNC_MODE, MODE_REALTIME_TRIGGER).build())
                    .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_REALTIME_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
