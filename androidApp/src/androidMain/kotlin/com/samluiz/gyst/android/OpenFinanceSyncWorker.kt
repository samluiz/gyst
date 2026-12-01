package com.samluiz.gyst.android

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.service.GoogleSheetsSyncService
import com.samluiz.gyst.logging.AppLogger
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
            openFinance.syncIfLiveEnabled(minIntervalSeconds = MIN_BACKGROUND_INTERVAL_SECONDS)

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
            }
            Result.success()
        } catch (error: Throwable) {
            AppLogger.e(TAG, "Background Open Finance sync failed (${error::class.simpleName})")
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val TAG = "OpenFinanceSyncWorker"
        private const val UNIQUE_WORK_NAME = "gyst_open_finance_periodic_sync"
        private const val REPEAT_INTERVAL_HOURS = 2L
        private const val MIN_BACKGROUND_INTERVAL_SECONDS = 3600L
        private const val MAX_RETRIES = 2

        fun schedulePeriodicSync(context: Context) {
            val constraints =
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            val request =
                PeriodicWorkRequestBuilder<OpenFinanceSyncWorker>(
                    REPEAT_INTERVAL_HOURS,
                    TimeUnit.HOURS,
                )
                    .setConstraints(constraints)
                    .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
