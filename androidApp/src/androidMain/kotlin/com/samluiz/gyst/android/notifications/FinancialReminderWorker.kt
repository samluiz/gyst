package com.samluiz.gyst.android.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.samluiz.gyst.android.widget.GystWidgetSnapshotStore
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.service.FinancialReminderRunner
import com.samluiz.gyst.logging.AppLogger
import org.koin.core.context.GlobalContext
import java.util.Locale
import java.util.concurrent.TimeUnit

class FinancialReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val runner = koin.getOrNull<FinancialReminderRunner>() ?: return Result.success()
        val settings = koin.getOrNull<SettingsRepository>()
        return try {
            val storedLang = settings?.getString("app.language") ?: "system"
            val languageCode =
                if (storedLang == "system") {
                    Locale.getDefault().language
                } else {
                    storedLang
                }
            runner.evaluateAndDispatch(languageCode = languageCode)
            runCatching { GystWidgetSnapshotStore.refreshFromKoin(applicationContext, koin) }
            Result.success()
        } catch (error: Throwable) {
            AppLogger.e(TAG, "Background financial reminder evaluation failed (${error::class.simpleName})")
            Result.success()
        }
    }

    companion object {
        private const val TAG = "FinancialReminderWorker"
        private const val UNIQUE_WORK_NAME = "gyst_financial_reminders_periodic"
        private const val REPEAT_INTERVAL_HOURS = 3L

        fun schedulePeriodicChecks(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<FinancialReminderWorker>(
                    REPEAT_INTERVAL_HOURS,
                    TimeUnit.HOURS,
                ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
