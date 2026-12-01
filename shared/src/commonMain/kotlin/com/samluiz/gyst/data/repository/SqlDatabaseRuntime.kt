package com.samluiz.gyst.data.repository

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.samluiz.gyst.db.GystDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val REQUIRED_SCHEMA_TABLES =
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

interface SqlDriverFactory {
    fun createDriver(): SqlDriver
}

class DatabaseHolder(
    initialDriver: SqlDriver,
    private val driverFactory: SqlDriverFactory,
) {
    constructor(driverFactory: SqlDriverFactory) : this(driverFactory.createDriver(), driverFactory)

    /**
     * Serializes every use of the active database with driver replacement.
     *
     * SQLDelight queries are synchronous, so callers must keep [block] limited to database work.
     * The gate is intentionally not reentrant: a repository operation must acquire it once around
     * its complete read, write, or transaction instead of calling another gated repository method.
     */
    private val accessGate = Mutex()
    private var activeDriver: SqlDriver = initialDriver
    private var activeDb: GystDatabase = GystDatabase(initialDriver)

    internal suspend fun <T> withDatabase(block: (GystDatabase) -> T): T =
        accessGate.withLock {
            block(activeDb)
        }

    suspend fun reloadDatabase() {
        accessGate.withLock {
            val newDriver = driverFactory.createDriver()
            val newDb =
                try {
                    GystDatabase(newDriver)
                } catch (failure: Throwable) {
                    runCatching { newDriver.close() }
                    throw failure
                }
            val oldDriver = activeDriver
            activeDriver = newDriver
            activeDb = newDb
            runCatching { oldDriver.close() }
        }
    }

    /**
     * Replaces the database storage while no repository can access the active driver.
     *
     * [install] must leave either the replacement at the driver's normal location or throw.
     * When opening or migrating the replacement fails, [rollback] restores the previous storage
     * before a recovery driver is opened. [commit] is cleanup-only and runs after the migrated
     * replacement is active.
     */
    suspend fun replaceDatabase(
        install: () -> Unit,
        rollback: () -> Unit,
        commit: () -> Unit,
    ) {
        accessGate.withLock {
            val oldDriver = activeDriver
            oldDriver.close()
            try {
                install()
                val (newDriver, newDb) = openDatabase()
                activeDriver = newDriver
                activeDb = newDb
                runCatching(commit)
            } catch (replacementFailure: Throwable) {
                runCatching(rollback)
                    .onFailure(replacementFailure::addSuppressed)
                try {
                    val (recoveryDriver, recoveryDb) = openDatabase()
                    activeDriver = recoveryDriver
                    activeDb = recoveryDb
                } catch (recoveryFailure: Throwable) {
                    replacementFailure.addSuppressed(recoveryFailure)
                }
                throw replacementFailure
            }
        }
    }

    private fun openDatabase(): Pair<SqlDriver, GystDatabase> {
        val driver = driverFactory.createDriver()
        return try {
            val existingTables =
                driver.executeQuery(
                    identifier = null,
                    sql = "SELECT name FROM sqlite_master WHERE type = 'table'",
                    mapper = { cursor ->
                        val names = mutableSetOf<String>()
                        while (cursor.next().value) {
                            cursor.getString(0)?.let(names::add)
                        }
                        QueryResult.Value(names)
                    },
                    parameters = 0,
                ).value
            val missingTables = REQUIRED_SCHEMA_TABLES - existingTables
            check(missingTables.isEmpty()) {
                "Database schema is missing required tables: ${missingTables.sorted().joinToString()}"
            }
            driver to GystDatabase(driver)
        } catch (failure: Throwable) {
            runCatching { driver.close() }
            throw failure
        }
    }
}
