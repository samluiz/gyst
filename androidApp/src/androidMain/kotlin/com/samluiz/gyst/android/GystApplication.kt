package com.samluiz.gyst.android

import android.app.Application
import com.samluiz.gyst.android.detection.AndroidDetectionRuntimeInitializer
import com.samluiz.gyst.android.detection.DetectedTransactionNotifier
import com.samluiz.gyst.android.openfinance.AndroidOpenFinanceActivityNotifier
import com.samluiz.gyst.di.initKoin
import com.samluiz.gyst.logging.AppLogger
import org.koin.core.context.GlobalContext

class GystApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        installAndroidLogging()
        initKoin(platformModule = androidPlatformModule(this))

        runCatching {
            GlobalContext.get().getOrNull<AndroidDetectionRuntimeInitializer>()?.initialize(this)
        }.onFailure { error ->
            AppLogger.e(
                TAG,
                "Automatic transaction detection initialization failed (${error::class.simpleName})",
            )
        }
        GlobalContext.get().get<DetectedTransactionNotifier>().ensureChannel()
        GlobalContext.get().get<AndroidOpenFinanceActivityNotifier>().ensureChannel()
        runCatching {
            OpenFinanceSyncWorker.schedulePeriodicSync(this)
        }.onFailure { error ->
            AppLogger.e(
                TAG,
                "Open Finance background sync scheduling failed (${error::class.simpleName})",
            )
        }
        runCatching {
            GoogleDriveAutoSyncWorker.schedulePeriodicSync(this)
        }.onFailure { error ->
            AppLogger.e(
                TAG,
                "Google Drive background auto-sync scheduling failed (${error::class.simpleName})",
            )
        }
    }

    private companion object {
        const val TAG = "GystApplication"
    }
}
