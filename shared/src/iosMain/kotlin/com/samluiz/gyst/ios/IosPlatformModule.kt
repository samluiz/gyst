package com.samluiz.gyst.ios

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.sqliter.DatabaseConfiguration
import com.samluiz.gyst.data.repository.SqlDriverFactory
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.importer.StatementFilePickerService
import com.samluiz.gyst.domain.importer.UnsupportedStatementFilePickerService
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickerService
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.service.AppUpdateService
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.ImageSourceService
import com.samluiz.gyst.domain.service.LedgerExportService
import com.samluiz.gyst.domain.service.NoOpAppUpdateService
import com.samluiz.gyst.domain.service.NoOpGoogleAuthSyncService
import com.samluiz.gyst.domain.service.UnsupportedAdvisorAttachmentPickerService
import com.samluiz.gyst.domain.service.UnsupportedAutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.UnsupportedImageSourceService
import com.samluiz.gyst.domain.service.UnsupportedLedgerExportService
import kotlinx.cinterop.ExperimentalForeignApi
import org.koin.core.module.Module
import org.koin.dsl.module
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
fun iosPlatformModule(): Module =
    module {
        single<SqlDriverFactory> {
            object : SqlDriverFactory {
                override fun createDriver(): SqlDriver =
                    NativeSqliteDriver(
                        schema = GystDatabase.Schema,
                        name = IOS_DATABASE_NAME,
                        onConfiguration = { configuration ->
                            configuration.withGystIosIntegrity(iosDocumentsDir())
                        },
                    )
            }
        }
        single<GoogleAuthSyncService> { NoOpGoogleAuthSyncService() }
        single<AppUpdateService> { NoOpAppUpdateService() }
        single<AdvisorSecretStore> { IosAdvisorSecretStore() }
        single<ImageSourceService> { UnsupportedImageSourceService() }
        single<StatementFilePickerService> { UnsupportedStatementFilePickerService() }
        single<AdvisorAttachmentPickerService> { UnsupportedAdvisorAttachmentPickerService }
        single<LedgerExportService> { UnsupportedLedgerExportService() }
        single<AutomaticTransactionDetectionService> { UnsupportedAutomaticTransactionDetectionService() }
    }

@OptIn(ExperimentalForeignApi::class)
private fun iosDocumentsDir(): String {
    val dirs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
    return (dirs.firstOrNull() as? String) ?: "."
}

internal fun DatabaseConfiguration.withGystIosIntegrity(basePath: String): DatabaseConfiguration =
    copy(
        extendedConfig =
            extendedConfig.copy(
                foreignKeyConstraints = true,
                basePath = basePath,
            ),
    )

private const val IOS_DATABASE_NAME = "gyst.db"
