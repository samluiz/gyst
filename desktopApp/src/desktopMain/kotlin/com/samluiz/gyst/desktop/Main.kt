package com.samluiz.gyst.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.app.GystRoot
import com.samluiz.gyst.data.repository.DatabaseRuntimeController
import com.samluiz.gyst.data.repository.SqlDriverFactory
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.di.initKoin
import com.samluiz.gyst.domain.importer.StatementFilePickerService
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickerService
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.service.AppUpdateService
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.ImageSourceService
import com.samluiz.gyst.domain.service.LedgerExportService
import com.samluiz.gyst.domain.service.UnsupportedAutomaticTransactionDetectionService
import com.samluiz.gyst.logging.AppLogger
import com.samluiz.gyst.presentation.AppNavigator
import com.samluiz.gyst.presentation.MainStore
import com.samluiz.gyst.presentation.MainTab
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.koin.core.context.GlobalContext
import org.koin.dsl.module
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.DriverManager

fun main() {
    val homeDir = Path.of(System.getProperty("user.home"), ".gyst")
    val dbPath = homeDir.resolve("gyst.db")
    val backupPath = homeDir.resolve("backup").resolve("gyst-backup.db")
    val logsPath = homeDir.resolve("logs").resolve("app.log")
    Files.createDirectories(homeDir)
    recoverInterruptedDesktopDatabaseReplacement(dbPath)
    AppLogger.addSink(DesktopFileLogSink(logsPath))
    AppLogger.i("DesktopMain", "Starting desktop app")
    initKoin(
        platformModule =
            module {
                single<SqlDriverFactory> {
                    object : SqlDriverFactory {
                        override fun createDriver(): SqlDriver = openDesktopDriver(dbPath, backupPath)
                    }
                }
                single<GoogleAuthSyncService> {
                    DesktopGoogleAuthSyncService(
                        dbPath = dbPath,
                        backupPath = backupPath,
                        databaseRuntimeController = get<DatabaseRuntimeController>(),
                    )
                }
                single<AppUpdateService> { DesktopAppUpdateService() }
                single<AdvisorSecretStore> { DesktopAdvisorSecretStore(homeDir.resolve("secrets").resolve("advisor.key")) }
                single<ImageSourceService> {
                    DesktopImageSourceService(homeDir.resolve("cache").resolve("transaction-import-images"))
                }
                single<StatementFilePickerService> { DesktopStatementFilePickerService() }
                single<AdvisorAttachmentPickerService> { DesktopAdvisorAttachmentPickerService() }
                single<LedgerExportService> { DesktopLedgerExportService() }
                single<AutomaticTransactionDetectionService> {
                    UnsupportedAutomaticTransactionDetectionService()
                }
            },
    )

    application {
        val appIcon =
            remember {
                val bytes =
                    requireNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream("app_icon.png")) {
                        "Desktop app icon resource is missing"
                    }.use { it.readBytes() }
                BitmapPainter(bytes.decodeToImageBitmap())
            }
        val windowState = rememberWindowState(width = 1280.dp, height = 840.dp)
        val navigator = remember { GlobalContext.get().get<AppNavigator>() }
        val store = remember { GlobalContext.get().get<MainStore>() }
        var isCommandPaletteOpen by remember { mutableStateOf(false) }

        Window(
            onCloseRequest = ::exitApplication,
            title = "Gyst",
            icon = appIcon,
            state = windowState,
            onPreviewKeyEvent = { event ->
                if (event.type != KeyEventType.KeyDown) return@Window false
                val mod = event.isCtrlPressed || event.isMetaPressed
                when {
                    mod && event.key == Key.K -> {
                        isCommandPaletteOpen = !isCommandPaletteOpen
                        true
                    }
                    event.key == Key.Escape && isCommandPaletteOpen -> {
                        isCommandPaletteOpen = false
                        true
                    }
                    mod && event.key == Key.One -> {
                        isCommandPaletteOpen = false
                        navigator.selectTab(MainTab.SUMMARY)
                        true
                    }
                    mod && event.key == Key.Two -> {
                        isCommandPaletteOpen = false
                        navigator.selectTab(MainTab.EXPENSES)
                        true
                    }
                    mod && event.key == Key.Three -> {
                        isCommandPaletteOpen = false
                        navigator.selectTab(MainTab.PLANNING)
                        true
                    }
                    mod && event.key == Key.Four -> {
                        isCommandPaletteOpen = false
                        navigator.selectTab(MainTab.PROFILE)
                        true
                    }
                    mod && event.key == Key.N -> {
                        isCommandPaletteOpen = false
                        navigator.selectTab(MainTab.EXPENSES)
                        true
                    }
                    else -> false
                }
            },
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                GystRoot()
                if (isCommandPaletteOpen) {
                    val commands =
                        remember(navigator, store) {
                            buildDesktopCommandItems(
                                navigator = navigator,
                                store = store,
                                onDismiss = { isCommandPaletteOpen = false },
                            )
                        }
                    DesktopCommandPaletteOverlay(
                        commands = commands,
                        onDismiss = { isCommandPaletteOpen = false },
                    )
                }
            }
        }
    }
}

private fun recoverInterruptedDesktopDatabaseReplacement(dbPath: Path) {
    val staged = dbPath.resolveSibling("${dbPath.fileName}.tmp")
    val previous = dbPath.resolveSibling("${dbPath.fileName}.bak")
    Files.deleteIfExists(staged)
    if (!Files.exists(previous)) return
    if (!Files.exists(dbPath)) {
        Files.move(previous, dbPath, StandardCopyOption.REPLACE_EXISTING)
        return
    }
    val replacementCommitted =
        runCatching {
            DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { connection ->
                val healthy =
                    connection.createStatement().use { statement ->
                        statement.executeQuery("PRAGMA quick_check(1)").use { result ->
                            result.next() && result.getString(1).equals("ok", ignoreCase = true)
                        }
                    }
                val version =
                    connection.createStatement().use { statement ->
                        statement.executeQuery("PRAGMA user_version").use { result ->
                            if (result.next()) result.getLong(1) else 0L
                        }
                    }
                healthy && version == GystDatabase.Schema.version
            }
        }.getOrDefault(false)
    if (replacementCommitted) {
        Files.deleteIfExists(previous)
    } else {
        deleteDbFiles(dbPath)
        Files.move(previous, dbPath, StandardCopyOption.REPLACE_EXISTING)
    }
}

private fun openDesktopDriver(
    dbPath: Path,
    backupPath: Path,
): SqlDriver {
    Files.createDirectories(dbPath.parent)
    ensureDesktopDbHealth(dbPath, backupPath)
    return runCatching {
        val driver = JdbcSqliteDriver(desktopSqliteUrl(dbPath))
        val currentVersion = readUserVersion(dbPath)
        val targetVersion = GystDatabase.Schema.version
        when {
            currentVersion > targetVersion -> {
                error(
                    "Database schema $currentVersion is newer than supported schema $targetVersion. " +
                        "Downgrading is not supported.",
                )
            }
            currentVersion <= 0L && !hasAnyUserTables(dbPath) -> {
                GystDatabase.Schema.create(driver)
                driver.setSchemaVersion(targetVersion)
            }
            currentVersion <= 0L -> {
                when {
                    hasCurrentSchema(dbPath) -> {
                        setUserVersion(dbPath, targetVersion)
                        AppLogger.w(
                            "DesktopMain",
                            "Detected existing current schema with user_version=0. Adopted DB at version=$targetVersion.",
                        )
                    }
                    hasLegacySchema(dbPath) -> {
                        val legacyVersion = 2L
                        setUserVersion(dbPath, legacyVersion)
                        GystDatabase.Schema.migrate(driver, legacyVersion, targetVersion)
                        driver.setSchemaVersion(targetVersion)
                        AppLogger.w(
                            "DesktopMain",
                            "Detected legacy schema with user_version=0. Migrated from v$legacyVersion to v$targetVersion.",
                        )
                    }
                    else -> {
                        error("Existing database has user_version=0 but schema is incompatible.")
                    }
                }
            }
            currentVersion < targetVersion -> {
                GystDatabase.Schema.migrate(driver, currentVersion, targetVersion)
                driver.setSchemaVersion(targetVersion)
            }
        }
        driver
    }.getOrElse { error ->
        val hasData = hasAnyUserTables(dbPath)
        if (hasData) {
            backupDbFiles(dbPath, backupPath, "desktop_migration_failed")
            throw IllegalStateException(
                "Desktop DB migration failed for non-empty database. " +
                    "A backup was created in ${backupPath.parent.toAbsolutePath()}. " +
                    "Refusing to overwrite existing data.",
                error,
            )
        }
        deleteDbFiles(dbPath)
        val fresh = JdbcSqliteDriver(desktopSqliteUrl(dbPath))
        GystDatabase.Schema.create(fresh)
        fresh.setSchemaVersion(GystDatabase.Schema.version)
        fresh
    }
}

/** SQLite JDBC opens connections per operation, so foreign keys must be a URL property. */
private fun desktopSqliteUrl(dbPath: Path): String = "jdbc:sqlite:${dbPath.toAbsolutePath()}?foreign_keys=on"

private fun SqlDriver.setSchemaVersion(version: Long) {
    execute(null, "PRAGMA user_version = $version", 0)
}

private fun ensureDesktopDbHealth(
    dbPath: Path,
    backupPath: Path,
) {
    if (!Files.exists(dbPath)) return
    val healthy =
        runCatching {
            DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { conn ->
                conn.createStatement().use { st ->
                    st.executeQuery("PRAGMA quick_check(1)").use { rs ->
                        rs.next() && rs.getString(1).equals("ok", ignoreCase = true)
                    }
                }
            }
        }.getOrDefault(false)
    if (!healthy) {
        backupDbFiles(dbPath, backupPath, "desktop_quick_check_failed")
        deleteDbFiles(dbPath)
    }
}

private fun readUserVersion(dbPath: Path): Long {
    if (!Files.exists(dbPath)) return 0L
    return runCatching {
        DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { conn ->
            conn.createStatement().use { st ->
                st.executeQuery("PRAGMA user_version").use { rs ->
                    if (rs.next()) rs.getLong(1) else 0L
                }
            }
        }
    }.getOrDefault(0L)
}

private fun setUserVersion(
    dbPath: Path,
    version: Long,
) {
    DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { conn ->
        conn.createStatement().use { st ->
            st.execute("PRAGMA user_version = $version")
        }
    }
}

private fun hasAnyUserTables(dbPath: Path): Boolean {
    if (!Files.exists(dbPath)) return false
    return runCatching {
        DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { conn ->
            conn.createStatement().use { st ->
                st.executeQuery(
                    """
                    SELECT COUNT(*) FROM sqlite_master
                    WHERE type='table'
                      AND name NOT LIKE 'sqlite_%'
                    """.trimIndent(),
                ).use { rs ->
                    rs.next() && rs.getInt(1) > 0
                }
            }
        }
    }.getOrDefault(false)
}

private fun hasCurrentSchema(dbPath: Path): Boolean {
    val currentTables =
        setOf(
            "category",
            "budget_month",
            "budget_allocation",
            "credit_card",
            "income_entry",
            "expense",
            "recurring_expense_series",
            "subscription",
            "installment_plan",
            "payment_schedule_item",
            "app_setting",
            "advisor_provider_profile",
            "advisor_conversation",
            "advisor_message",
            "transaction_import_session",
            "transaction_import_source",
            "transaction_candidate",
            "notification_ingestion",
            "monitored_application",
            "expense_origin",
            "open_finance_imported_tx",
        )
    return hasTablesAndExpenseColumns(dbPath, currentTables)
}

private fun hasLegacySchema(dbPath: Path): Boolean {
    val legacyTables =
        setOf(
            "category",
            "budget_month",
            "budget_allocation",
            "expense",
            "subscription",
            "installment_plan",
            "payment_schedule_item",
            "app_setting",
        )
    return hasTablesAndExpenseColumns(dbPath, legacyTables)
}

private fun hasTablesAndExpenseColumns(
    dbPath: Path,
    requiredTables: Set<String>,
): Boolean {
    if (!Files.exists(dbPath)) return false
    return runCatching {
        DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { conn ->
            val presentTables =
                conn.createStatement().use { st ->
                    st.executeQuery("SELECT name FROM sqlite_master WHERE type='table'").use { rs ->
                        buildSet {
                            while (rs.next()) add(rs.getString(1))
                        }
                    }
                }
            if (!requiredTables.all { it in presentTables }) return@runCatching false

            val expenseColumns =
                conn.createStatement().use { st ->
                    st.executeQuery("PRAGMA table_info(expense)").use { rs ->
                        buildSet {
                            while (rs.next()) add(rs.getString("name"))
                        }
                    }
                }
            setOf("recurrence_type", "schedule_item_id").all { it in expenseColumns }
        }
    }.getOrDefault(false)
}

private fun backupDbFiles(
    dbPath: Path,
    backupPath: Path,
    reason: String,
) {
    runCatching { Files.createDirectories(backupPath.parent) }
    val stamp = System.currentTimeMillis()
    listOf(
        dbPath,
        Path.of("$dbPath-wal"),
        Path.of("$dbPath-shm"),
    ).forEach { source ->
        if (!Files.exists(source)) return@forEach
        val target = backupPath.parent.resolve("${source.fileName}.$reason.$stamp.bak")
        runCatching {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

private fun deleteDbFiles(dbPath: Path) {
    listOf(
        dbPath,
        Path.of("$dbPath-wal"),
        Path.of("$dbPath-shm"),
    ).forEach { source ->
        runCatching { Files.deleteIfExists(source) }
    }
}
