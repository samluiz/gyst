package com.samluiz.gyst.domain.usecase

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.data.repository.DatabaseHolder
import com.samluiz.gyst.data.repository.SqlBudgetRepository
import com.samluiz.gyst.data.repository.SqlCategoryRepository
import com.samluiz.gyst.data.repository.SqlCreditCardRepository
import com.samluiz.gyst.data.repository.SqlDriverFactory
import com.samluiz.gyst.data.repository.SqlExpenseRepository
import com.samluiz.gyst.data.repository.SqlIncomeRepository
import com.samluiz.gyst.data.repository.SqlInstallmentRepository
import com.samluiz.gyst.data.repository.SqlLocalDataMaintenanceRepository
import com.samluiz.gyst.data.repository.SqlPlannedExpenseRepository
import com.samluiz.gyst.data.repository.SqlSavingsRepository
import com.samluiz.gyst.data.repository.SqlScheduleRepository
import com.samluiz.gyst.data.repository.SqlSettingsRepository
import com.samluiz.gyst.data.repository.SqlSubscriptionRepository
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.FinanceSettingKeys
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.YearMonth
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class DemoSandboxSeederTest {
    private lateinit var driver: SqlDriver
    private lateinit var holder: DatabaseHolder
    private lateinit var categories: SqlCategoryRepository
    private lateinit var budgets: SqlBudgetRepository
    private lateinit var creditCards: SqlCreditCardRepository
    private lateinit var expenses: SqlExpenseRepository
    private lateinit var incomes: SqlIncomeRepository
    private lateinit var installments: SqlInstallmentRepository
    private lateinit var subscriptions: SqlSubscriptionRepository
    private lateinit var schedules: SqlScheduleRepository
    private lateinit var savings: SqlSavingsRepository
    private lateinit var settings: SqlSettingsRepository
    private lateinit var plannedExpenses: SqlPlannedExpenseRepository
    private lateinit var maintenance: SqlLocalDataMaintenanceRepository
    private lateinit var seeder: DemoSandboxSeeder

    private val fixedNow = Instant.parse("2026-12-10T12:00:00Z")

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        GystDatabase.Schema.create(driver)
        holder =
            DatabaseHolder(
                initialDriver = driver,
                driverFactory =
                    object : SqlDriverFactory {
                        override fun createDriver(): SqlDriver = error("unused")
                    },
            )
        categories = SqlCategoryRepository(holder)
        budgets = SqlBudgetRepository(holder)
        creditCards = SqlCreditCardRepository(holder)
        expenses = SqlExpenseRepository(holder)
        incomes = SqlIncomeRepository(holder)
        installments = SqlInstallmentRepository(holder)
        subscriptions = SqlSubscriptionRepository(holder)
        schedules = SqlScheduleRepository(holder)
        savings = SqlSavingsRepository(holder)
        settings = SqlSettingsRepository(holder)
        plannedExpenses = SqlPlannedExpenseRepository(holder)
        maintenance = SqlLocalDataMaintenanceRepository(holder)
        seeder =
            DemoSandboxSeeder(
                categoryRepository = categories,
                budgetRepository = budgets,
                creditCardRepository = creditCards,
                expenseRepository = expenses,
                incomeRepository = incomes,
                installmentRepository = installments,
                subscriptionRepository = subscriptions,
                scheduleRepository = schedules,
                savingsRepository = savings,
                settingsRepository = settings,
                plannedExpenseRepository = plannedExpenses,
                localDataMaintenanceRepository = maintenance,
                now = { fixedNow },
            )
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun seedDemoDataPopulatesCompleteBrazilianCycleAndSetsFlag() =
        runTest {
            val cycleMonth = seeder.seedDemoData(referenceDate = LocalDate(2026, 12, 10))
            assertEquals(YearMonth(2026, 12), cycleMonth)

            // Demo flag & custom payday cycle
            assertTrue(seeder.isDemoMode())
            assertEquals("true", settings.getString(DemoSandboxSeeder.KEY_DEMO_MODE))
            assertEquals(
                BudgetCycleMode.PENULTIMATE_BUSINESS_DAY.id,
                settings.getString(FinanceSettingKeys.CYCLE_MODE),
            )

            // 2 bank credit cards
            val cards = creditCards.listActive()
            assertEquals(2, cards.size)
            assertTrue(cards.any { it.id == DemoSandboxSeeder.CARD_NUBANK_ID })
            assertTrue(cards.any { it.id == DemoSandboxSeeder.CARD_INTER_ID })

            // 2 active installments ending in upcoming months
            val activeInstallments = installments.listActive()
            assertEquals(2, activeInstallments.size)
            assertTrue(activeInstallments.all { it.endYearMonth > cycleMonth })

            // 2 fixed bills
            val activeSubs = subscriptions.listActive()
            assertEquals(2, activeSubs.size)

            // 1 savings reserve & 1 linked goal
            val reserves = savings.listReserves()
            val goals = savings.listGoals()
            assertEquals(1, reserves.size)
            assertEquals(1, goals.size)
            assertEquals(goals.single().id, reserves.single().linkedGoalId)
            assertEquals(1_850_000L, reserves.single().balanceCents)
            assertEquals(3_000_000L, goals.single().targetAmountCents)

            // Next-cycle card bill preview
            val planned = plannedExpenses.listActive()
            assertEquals(1, planned.size)
            assertEquals(DemoSandboxSeeder.CARD_INTER_ID, planned.single().creditCardId)

            // Realistic expenses and incomes strictly inside FinancialCycle bounds
            val config = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
            val (cycleStart, cycleEnd) = FinancialCycle.bounds(cycleMonth, config)
            val allExpenses = expenses.byDateRange(cycleStart, cycleEnd)
            val allIncomes = incomes.byDateRange(cycleStart, cycleEnd)
            assertTrue(allExpenses.size >= 8)
            assertTrue(allExpenses.any { it.id == "demo_exp_bill_nubank_paid" })
            assertEquals(2, allIncomes.size)
            assertEquals(970_000L, allIncomes.sumOf { it.amountCents })
        }

    @Test
    fun clearDemoDataLeavesZeroResidueAcrossDatabase() =
        runTest {
            seeder.seedDemoData(referenceDate = LocalDate(2026, 12, 10))
            assertTrue(seeder.isDemoMode())

            val cleared = seeder.clearDemoData()
            assertTrue(cleared)
            assertFalse(seeder.isDemoMode())
            assertNull(settings.getString(DemoSandboxSeeder.KEY_DEMO_MODE))
            assertNull(settings.getString(FinanceSettingKeys.CYCLE_MODE))
            assertTrue(categories.list().isEmpty())
            assertTrue(budgets.listMonths().isEmpty())
            assertTrue(creditCards.list().isEmpty())
            assertTrue(installments.list().isEmpty())
            assertTrue(subscriptions.list().isEmpty())
            assertTrue(savings.listReserves().isEmpty())
            assertTrue(savings.listGoals().isEmpty())
            assertTrue(expenses.listAll().isEmpty())
            assertTrue(incomes.listAll().isEmpty())
        }

    @Test
    fun clearDemoDataRefusesToWipeWhenNotInDemoMode() =
        runTest {
            settings.setString(FinanceSettingKeys.CYCLE_MODE, BudgetCycleMode.FIFTH_BUSINESS_DAY.id)
            assertFalse(seeder.isDemoMode())

            val cleared = seeder.clearDemoData()
            assertFalse(cleared)
            assertEquals(
                BudgetCycleMode.FIFTH_BUSINESS_DAY.id,
                settings.getString(FinanceSettingKeys.CYCLE_MODE),
            )
        }
}
