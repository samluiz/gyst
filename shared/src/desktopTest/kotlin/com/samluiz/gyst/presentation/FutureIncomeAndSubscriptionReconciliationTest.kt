package com.samluiz.gyst.presentation

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.data.advisor.OpenAiCompatibleAdvisorService
import com.samluiz.gyst.data.advisor.OpenAiCompatibleProviderClient
import com.samluiz.gyst.data.importer.DefaultImageImportService
import com.samluiz.gyst.data.repository.DatabaseHolder
import com.samluiz.gyst.data.repository.SqlBudgetRepository
import com.samluiz.gyst.data.repository.SqlCandidateApprovalRepository
import com.samluiz.gyst.data.repository.SqlCategoryRepository
import com.samluiz.gyst.data.repository.SqlCommitmentPaymentRepository
import com.samluiz.gyst.data.repository.SqlConversationRepository
import com.samluiz.gyst.data.repository.SqlCreditCardRepository
import com.samluiz.gyst.data.repository.SqlDriverFactory
import com.samluiz.gyst.data.repository.SqlExpenseRepository
import com.samluiz.gyst.data.repository.SqlIncomeRepository
import com.samluiz.gyst.data.repository.SqlInstallmentRepository
import com.samluiz.gyst.data.repository.SqlLocalDataMaintenanceRepository
import com.samluiz.gyst.data.repository.SqlOpenFinanceRepository
import com.samluiz.gyst.data.repository.SqlPlannedExpenseRepository
import com.samluiz.gyst.data.repository.SqlPlannedIncomeRepository
import com.samluiz.gyst.data.repository.SqlProviderProfileRepository
import com.samluiz.gyst.data.repository.SqlRecurringExpenseRepository
import com.samluiz.gyst.data.repository.SqlSavingsRepository
import com.samluiz.gyst.data.repository.SqlScheduleRepository
import com.samluiz.gyst.data.repository.SqlSettingsRepository
import com.samluiz.gyst.data.repository.SqlSubscriptionRepository
import com.samluiz.gyst.data.repository.SqlTransactionCandidateRepository
import com.samluiz.gyst.data.repository.SqlTransactionImportRepository
import com.samluiz.gyst.data.sync.DefaultGoogleSheetsSyncService
import com.samluiz.gyst.data.sync.GoogleSheetsWorkbookTransport
import com.samluiz.gyst.data.sync.SyncedSpreadsheetInfo
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.export.GoogleSheetsWorkbookSnapshot
import com.samluiz.gyst.domain.export.SheetCell
import com.samluiz.gyst.domain.export.SheetTabRole
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.service.GoogleAuthSyncService
import com.samluiz.gyst.domain.service.GoogleSyncState
import com.samluiz.gyst.domain.service.NoOpAppUpdateService
import com.samluiz.gyst.domain.service.UnsupportedAutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.UnsupportedImageSourceService
import com.samluiz.gyst.domain.service.UnsupportedLedgerExportService
import com.samluiz.gyst.domain.usecase.AddOrUpdateExpenseUseCase
import com.samluiz.gyst.domain.usecase.ComputeCashFlowForecastUseCase
import com.samluiz.gyst.domain.usecase.ComputeMonthlySummaryUseCase
import com.samluiz.gyst.domain.usecase.CreateBudgetMonthUseCase
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.DeleteExpenseUseCase
import com.samluiz.gyst.domain.usecase.HandleMonthRolloverUseCase
import com.samluiz.gyst.domain.usecase.MarkSchedulePaidUseCase
import com.samluiz.gyst.domain.usecase.SeedDataInitializer
import com.samluiz.gyst.domain.usecase.SetBudgetAllocationsUseCase
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import com.samluiz.gyst.domain.usecase.monthBounds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class FutureIncomeAndSubscriptionReconciliationTest {
    @Test
    fun shortHistoryFutureMonthsStayAnchoredInStoreAndGoogleSheets() =
        runBlocking {
            val env = createEnvironment(now = Instant.parse("2026-12-02T15:00:00Z"))
            try {
                env.settingsRepo.setString(StoreSavingsActions.KEY_CYCLE_MODE, BudgetCycleMode.PENULTIMATE_BUSINESS_DAY.id)
                env.store.bootstrapAndAwait()

                // Short 30-day history: incomplete Nov 2026 (R$ 139,49) + full Dec 2026 (R$ 13.691,86 + R$ 164,45 refund)
                env.incomeRepo.upsert(
                    IncomeEntry(
                        id = "inc-nov-partial",
                        receivedAt = LocalDate(2026, 11, 25),
                        amountCents = 13_949L,
                        description = "Pix parcial",
                        kind = IncomeKind.INCOME,
                        createdAt = env.now,
                    ),
                )
                env.incomeRepo.upsert(
                    IncomeEntry(
                        id = "inc-dec-salary",
                        receivedAt = LocalDate(2026, 11, 27),
                        amountCents = 1_369_186L,
                        description = "Salário",
                        kind = IncomeKind.INCOME,
                        createdAt = env.now,
                    ),
                )
                env.incomeRepo.upsert(
                    IncomeEntry(
                        id = "inc-dec-refund",
                        receivedAt = LocalDate(2026, 12, 1),
                        amountCents = 16_445L,
                        description = "Estorno",
                        kind = IncomeKind.REFUND,
                        createdAt = env.now,
                    ),
                )
                // Add an already-posted Jan 2027 open card bill charge so Jan 2027 appears in Sheets Resumo
                val catId = env.categoryRepo.list().first().id
                env.expenseRepo.upsert(
                    Expense(
                        id = "exp-nov-var",
                        occurredAt = LocalDate(2026, 11, 24),
                        amountCents = 88_803L,
                        categoryId = catId,
                        note = "Mercado Nov",
                        merchant = "Mercado",
                        paymentMethod = PaymentMethod.DEBIT,
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )
                env.expenseRepo.upsert(
                    Expense(
                        id = "exp-jan-bill",
                        occurredAt = LocalDate(2027, 1, 4),
                        amountCents = 219_471L,
                        categoryId = catId,
                        note = "Fatura Jan",
                        merchant = "Cartão",
                        paymentMethod = PaymentMethod.CREDIT,
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )

                val decState = env.store.selectMonthAndAwait(YearMonth(2026, 12))
                assertEquals(1_385_631L, decState.summary?.totalIncomeCents)
                assertEquals(1_369_186L, decState.forecast[1].incomeCents)
                assertEquals(1_369_186L, decState.forecast[4].incomeCents)

                // Selecting Jan 2027 and Apr 2027 (+4M) must NEVER drop to R$ 139,49, half-median, or R$ 0,00
                val janState = env.store.selectMonthAndAwait(YearMonth(2027, 1))
                assertEquals(1_369_186L, janState.summary?.totalIncomeCents)

                val aprState = env.store.selectMonthAndAwait(YearMonth(2027, 4))
                assertEquals(1_369_186L, aprState.summary?.totalIncomeCents)
                assertEquals(decState.variableSpendBaselineCents, aprState.variableSpendBaselineCents)

                // Google Sheets Resumo[jan./2027] MUST match Projeção 12M[jan./2027] (R$ 13.691,86, never R$ 139,49)
                val capturedWorkbook = env.syncSheetsAndCapture()
                assertNotNull(capturedWorkbook)
                val summaryTab = capturedWorkbook.tabs.first { it.role == SheetTabRole.SUMMARY }
                val forecastTab = capturedWorkbook.tabs.first { it.role == SheetTabRole.FORECAST }
                val janSummaryIncome =
                    summaryTab.rows
                        .first { (it.getOrNull(0) as? SheetCell.MonthDate)?.yearMonth == YearMonth(2027, 1) }
                        .let { (it[1] as SheetCell.CurrencyCents).cents }
                val janForecastIncome =
                    forecastTab.rows
                        .first { (it.getOrNull(0) as? SheetCell.MonthDate)?.yearMonth == YearMonth(2027, 1) }
                        .let { (it[1] as SheetCell.CurrencyCents).cents }
                assertEquals(1_369_186L, janForecastIncome)
                assertEquals(janForecastIncome, janSummaryIncome)

                // Explicit forward budget overrides future months consistently across Store + Forecast + Sheets
                env.store.selectMonthAndAwait(YearMonth(2027, 1))
                env.store.saveIncome(1_250_000L, applyForward = true)
                awaitActionSettled(env.store)
                assertEquals(1_250_000L, env.store.refreshAndAwait().summary?.totalIncomeCents)
                val aprAfterManual = env.store.selectMonthAndAwait(YearMonth(2027, 4))
                assertEquals(1_250_000L, aprAfterManual.summary?.totalIncomeCents)
            } finally {
                env.close()
            }
        }

    @Test
    fun toggleCreditCardExpenseAsFixedReconcilesNextMonthOpenBillImmediately() =
        runBlocking {
            val env = createEnvironment(now = Instant.parse("2026-12-02T15:00:00Z"))
            try {
                env.settingsRepo.setString(StoreSavingsActions.KEY_CYCLE_MODE, BudgetCycleMode.PENULTIMATE_BUSINESS_DAY.id)
                env.store.bootstrapAndAwait()

                val catId = env.categoryRepo.list().first().id
                env.cardRepo.upsert(
                    CreditCard(
                        id = "card-mp",
                        name = "Mercado Pago",
                        closingDay = 27,
                        dueDay = 4,
                        active = true,
                    ),
                )
                // Dec 2026 + already-billed Jan 2027 credit card charges for YouTube & Claro
                env.expenseRepo.upsert(
                    Expense(
                        id = "exp-yt-dec",
                        occurredAt = LocalDate(2026, 12, 4),
                        amountCents = 5_390L,
                        categoryId = catId,
                        note = "Google YouTube",
                        merchant = "Google YouTube",
                        paymentMethod = PaymentMethod.CREDIT,
                        creditCardId = "card-mp",
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )
                env.expenseRepo.upsert(
                    Expense(
                        id = "exp-yt-jan",
                        occurredAt = LocalDate(2027, 1, 4),
                        amountCents = 5_390L,
                        categoryId = catId,
                        note = "Google YouTube",
                        merchant = "Google YouTube",
                        paymentMethod = PaymentMethod.CREDIT,
                        creditCardId = "card-mp",
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )
                env.expenseRepo.upsert(
                    Expense(
                        id = "exp-claro-dec",
                        occurredAt = LocalDate(2026, 12, 4),
                        amountCents = 3_462L,
                        categoryId = catId,
                        note = "Claro Pgto Fatu Mensal",
                        merchant = "Claro Pgto Fatu Mensal",
                        paymentMethod = PaymentMethod.CREDIT,
                        creditCardId = "card-mp",
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )
                env.expenseRepo.upsert(
                    Expense(
                        id = "exp-claro-jan",
                        occurredAt = LocalDate(2027, 1, 4),
                        amountCents = 3_390L,
                        categoryId = catId,
                        note = "Claro Pgto Fatu Mensal",
                        merchant = "Claro Pgto Fatu Mensal",
                        paymentMethod = PaymentMethod.CREDIT,
                        creditCardId = "card-mp",
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )

                env.store.selectMonthAndAwait(YearMonth(2026, 12))

                env.store.toggleExpenseAsFixedRecurring("exp-yt-dec", "Adicionado", "Removido")
                awaitActionSettled(env.store)
                env.store.toggleExpenseAsFixedRecurring("exp-claro-dec", "Adicionado", "Removido")
                awaitActionSettled(env.store)

                // Both Dec 2026 AND Jan 2027 must be PAID immediately (zero double-counting before any Open Finance sync)
                val (decStart, decEnd) = monthBounds(YearMonth(2026, 12))
                val (janStart, janEnd) = monthBounds(YearMonth(2027, 1))
                val (febStart, febEnd) = monthBounds(YearMonth(2027, 2))
                val decSubs = env.scheduleRepo.byDateRange(decStart, decEnd).filter { it.kind == ScheduleKind.SUBSCRIPTION }
                val janSubs = env.scheduleRepo.byDateRange(janStart, janEnd).filter { it.kind == ScheduleKind.SUBSCRIPTION }
                val febSubs = env.scheduleRepo.byDateRange(febStart, febEnd).filter { it.kind == ScheduleKind.SUBSCRIPTION }

                assertEquals(2, decSubs.size)
                assertTrue(decSubs.all { it.status == ScheduleStatus.PAID })
                assertEquals(2, janSubs.size)
                assertTrue(janSubs.all { it.status == ScheduleStatus.PAID })
                // Feb 2027 stays DUE so both subscriptions project into future bills & 12M forecast
                assertEquals(2, febSubs.size)
                assertTrue(febSubs.all { it.status == ScheduleStatus.DUE })

                val janState = env.store.selectMonthAndAwait(YearMonth(2027, 1))
                assertEquals(0L, janState.summary?.commitmentsCents)
                assertEquals(5_390L + 3_390L, janState.summary?.spentTotalCents)

                val febState = env.store.selectMonthAndAwait(YearMonth(2027, 2))
                assertEquals(5_390L + 3_462L, febState.summary?.commitmentsCents)
            } finally {
                env.close()
            }
        }

    @Test
    fun categoryCatalogUpgradeAddsMissingDefaultsWithoutDuplicatesAndReclassifiesOutrosOnly() =
        runBlocking {
            val env = createEnvironment(now = Instant.parse("2026-12-02T15:00:00Z"))
            try {
                // Simulate existing pre-v3.6.0 install with custom "Comida" and expenses stuck in "Outros"
                env.settingsRepo.setString("seeded", "true")
                env.categoryRepo.upsert(Category("c-home", "Moradia", CategoryType.ESSENTIAL))
                env.categoryRepo.upsert(Category("c-food", "Comida", CategoryType.VARIABLE))
                env.categoryRepo.upsert(Category("c-other", "Outros", CategoryType.VARIABLE))
                env.expenseRepo.upsert(
                    Expense(
                        id = "e-manual",
                        occurredAt = LocalDate(2026, 12, 1),
                        amountCents = 50_000L,
                        categoryId = "c-home",
                        note = "Compra manual preservada",
                        merchant = "Outback",
                        paymentMethod = PaymentMethod.CREDIT,
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )
                env.expenseRepo.upsert(
                    Expense(
                        id = "e-outros-pharma",
                        occurredAt = LocalDate(2026, 12, 1),
                        amountCents = 12_000L,
                        categoryId = "c-other",
                        note = "Drogaria Globo",
                        merchant = "Drogaria Globo",
                        paymentMethod = PaymentMethod.CREDIT,
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )
                env.expenseRepo.upsert(
                    Expense(
                        id = "e-outros-pet",
                        occurredAt = LocalDate(2026, 12, 1),
                        amountCents = 15_000L,
                        categoryId = "c-other",
                        note = "Animais e Cia",
                        merchant = "Animais e Cia",
                        paymentMethod = PaymentMethod.CREDIT,
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )
                env.expenseRepo.upsert(
                    Expense(
                        id = "e-outros-food",
                        occurredAt = LocalDate(2026, 12, 1),
                        amountCents = 9_500L,
                        categoryId = "c-other",
                        note = "Outback Shopping",
                        merchant = "Outback Shopping",
                        paymentMethod = PaymentMethod.CREDIT,
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = env.now,
                    ),
                )

                env.store.bootstrapAndAwait()

                val cats = env.categoryRepo.list()
                // "Alimentação" was NOT duplicated because user already had "Comida"
                assertTrue(cats.none { it.name == "Alimentação" })
                assertTrue(cats.any { it.name == "Saúde" })
                assertTrue(cats.any { it.name == "Pets" })
                assertTrue(cats.any { it.name == "Vestuário" })
                assertTrue(cats.any { it.name == "Compras" })
                assertTrue(cats.any { it.name == "Lazer" })
                assertTrue(cats.any { it.name == "Educação" })

                // Manual non-Outros expense was preserved, while Outros expenses jumped into exact categories
                assertEquals("c-home", env.expenseRepo.getById("e-manual")?.categoryId)
                assertEquals("cat_saude", env.expenseRepo.getById("e-outros-pharma")?.categoryId)
                assertEquals("cat_pets", env.expenseRepo.getById("e-outros-pet")?.categoryId)
                assertEquals("c-food", env.expenseRepo.getById("e-outros-food")?.categoryId)
            } finally {
                env.close()
            }
        }

    private suspend fun awaitActionSettled(store: MainStore) {
        delay(80)
        store.refreshAndAwait()
    }

    @Test
    fun fixedAndOneTimePlannedIncomesReflectInSummaryAndForecastWithoutCarryOver() =
        runBlocking {
            val env = createEnvironment(now = Instant.parse("2026-12-02T15:00:00Z"))
            try {
                env.store.bootstrapAndAwait()
                val dec2026 = YearMonth(2026, 12)
                val jan2027 = YearMonth(2027, 1)
                val feb2027 = YearMonth(2027, 2)

                // Add fixed monthly salary (R$ 8.000,00) + one-time 13th salary in Dec 2026 (R$ 4.000,00)
                env.store.addPlannedIncome(
                    name = "Salário",
                    amountCents = 800_000L,
                    recurringMonthly = true,
                    expectedDay = 5,
                    startYearMonth = dec2026,
                    endYearMonth = null,
                    note = "Mensal",
                )
                env.store.addPlannedIncome(
                    name = "13º Salário",
                    amountCents = 400_000L,
                    recurringMonthly = false,
                    expectedDay = 20,
                    startYearMonth = dec2026,
                    endYearMonth = null,
                    note = "Extra",
                )
                delay(150)
                env.store.refreshAndAwait()

                // Dec 2026 should combine both (R$ 12.000,00)
                assertEquals(2, env.store.state.value.plannedIncomes.size)
                val decSummary = env.store.state.value.summary
                assertNotNull(decSummary)
                assertEquals(1_200_000L, decSummary.plannedIncomeCents)
                assertEquals(1_200_000L, decSummary.totalIncomeCents)

                // Forecast for Jan 2027 and Feb 2027 should only include the fixed R$ 8.000,00 (no 13th carry-over)
                val forecastByMonth = env.store.state.value.forecast.associateBy { it.yearMonth }
                assertEquals(1_200_000L, forecastByMonth[dec2026]?.incomeCents)
                assertEquals(800_000L, forecastByMonth[jan2027]?.incomeCents)
                assertEquals(800_000L, forecastByMonth[feb2027]?.incomeCents)

                // Marking 13th salary as received in Dec 2026 marks that month received and logs IncomeEntry in manual mode
                val thirteenth = env.store.state.value.plannedIncomes.first { !it.recurringMonthly }
                env.store.markPlannedIncomeReceived(thirteenth.id, dec2026)
                delay(150)
                env.store.refreshAndAwait()

                val updatedThirteenth = env.store.state.value.plannedIncomes.first { it.id == thirteenth.id }
                assertTrue(updatedThirteenth.isReceivedForMonth(dec2026))
                assertTrue(env.store.state.value.incomes.any { it.description == "13º Salário" && it.amountCents == 400_000L })

                // Navigating to Jan 2027 shows only R$ 8.000,00 planned income
                env.store.selectMonth(jan2027)
                delay(150)
                env.store.refreshAndAwait()
                assertEquals(800_000L, env.store.state.value.summary?.plannedIncomeCents)
            } finally {
                env.close()
            }
        }

    @Test
    fun plannedExpenseDatedOnNextCycleStartCountsInNextCycleNotCurrentCycle() =
        runBlocking {
            val env = createEnvironment(now = Instant.parse("2026-12-10T15:00:00Z"))
            try {
                env.store.bootstrapAndAwait()
                val dec2026 = YearMonth(2026, 12)
                val jan2027 = YearMonth(2027, 1)

                // Configure penultimate business day cycle: Dec 2026 = 2026-11-27..2026-12-29, Jan 2027 = 2026-12-30..2027-01-27
                env.store.setFinancialCycle(BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
                awaitActionSettled(env.store)

                val catId = env.store.state.value.categories.first().id
                // Add a planned expense dated 2026-12-30 (inside Jan 2027 cycle, outside Dec 2026 cycle)
                env.store.addPlannedExpense(
                    name = "IPVA Antecipado",
                    amountCents = 150_000L,
                    dueDate = LocalDate(2026, 12, 30),
                    categoryId = catId,
                    creditCardId = null,
                    note = null,
                )
                awaitActionSettled(env.store)

                val decState = env.store.selectMonthAndAwait(dec2026)
                assertEquals(0L, decState.summary?.commitmentsCents)
                assertTrue(decState.selectedMonthSchedules.none { it.kind == ScheduleKind.PLANNED })

                val forecastByMonth = decState.forecast.associateBy { it.yearMonth }
                assertEquals(0L, forecastByMonth[dec2026]?.commitmentsCents)
                assertEquals(150_000L, forecastByMonth[jan2027]?.commitmentsCents)

                val janState = env.store.selectMonthAndAwait(jan2027)
                assertEquals(150_000L, janState.summary?.commitmentsCents)
                assertTrue(janState.selectedMonthSchedules.any { it.kind == ScheduleKind.PLANNED && it.amountCents == 150_000L })
            } finally {
                env.close()
            }
        }

    @Test
    fun plannedIncomePerCycleOverrideChangesOnlyTargetCycleInSummaryAndForecast() =
        runBlocking {
            val env = createEnvironment(now = Instant.parse("2026-12-10T15:00:00Z"))
            try {
                env.store.bootstrapAndAwait()
                val dec2026 = YearMonth(2026, 12)
                val jan2027 = YearMonth(2027, 1)
                val feb2027 = YearMonth(2027, 2)
                val mar2027 = YearMonth(2027, 3)

                env.store.addPlannedIncome(
                    name = "Salário",
                    amountCents = 800_000L,
                    recurringMonthly = true,
                    expectedDay = 5,
                    startYearMonth = dec2026,
                    endYearMonth = null,
                    note = null,
                )
                awaitActionSettled(env.store)

                val salary = env.store.state.value.plannedIncomes.first()
                // Override ONLY February 2027 to R$ 6.500,00
                env.store.updatePlannedIncomeForCycle(salary.id, feb2027, 650_000L)
                awaitActionSettled(env.store)

                val decState = env.store.selectMonthAndAwait(dec2026)
                val forecastByMonth = decState.forecast.associateBy { it.yearMonth }
                assertEquals(800_000L, forecastByMonth[dec2026]?.incomeCents)
                assertEquals(800_000L, forecastByMonth[jan2027]?.incomeCents)
                assertEquals(650_000L, forecastByMonth[feb2027]?.incomeCents)
                assertEquals(800_000L, forecastByMonth[mar2027]?.incomeCents)

                val febState = env.store.selectMonthAndAwait(feb2027)
                assertEquals(650_000L, febState.summary?.plannedIncomeCents)
                assertEquals(650_000L, febState.summary?.totalIncomeCents)

                val marState = env.store.selectMonthAndAwait(mar2027)
                assertEquals(800_000L, marState.summary?.plannedIncomeCents)
            } finally {
                env.close()
            }
        }

    private fun createEnvironment(now: Instant): TestEnv {
        val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        GystDatabase.Schema.create(driver)
        val holder =
            DatabaseHolder(
                initialDriver = driver,
                driverFactory =
                    object : SqlDriverFactory {
                        override fun createDriver(): SqlDriver = error("Test does not reload DB")
                    },
            )
        val nowProvider = { now }
        val categoryRepo = SqlCategoryRepository(holder)
        val budgetRepo = SqlBudgetRepository(holder)
        val expenseRepo = SqlExpenseRepository(holder)
        val incomeRepo = SqlIncomeRepository(holder)
        val plannedExpenseRepo = SqlPlannedExpenseRepository(holder)
        val plannedIncomeRepo = SqlPlannedIncomeRepository(holder)
        val cardRepo = SqlCreditCardRepository(holder)
        val recurringRepo = SqlRecurringExpenseRepository(holder)
        val subscriptionRepo = SqlSubscriptionRepository(holder)
        val installmentRepo = SqlInstallmentRepository(holder)
        val scheduleRepo = SqlScheduleRepository(holder)
        val commitmentPaymentRepo = SqlCommitmentPaymentRepository(holder)
        val settingsRepo = SqlSettingsRepository(holder)
        val savingsRepo = SqlSavingsRepository(holder)
        val openFinanceRepo = SqlOpenFinanceRepository(holder)
        val maintenanceRepo = SqlLocalDataMaintenanceRepository(holder)
        val profileRepo = SqlProviderProfileRepository(holder)
        val conversationRepo = SqlConversationRepository(holder)
        val importRepo = SqlTransactionImportRepository(holder)
        val candidateRepo = SqlTransactionCandidateRepository(holder)
        val approvalRepo = SqlCandidateApprovalRepository(holder)

        val secretStore = InMemorySecretStore()
        val seedDataInitializer = SeedDataInitializer(categoryRepo, settingsRepo, budgetRepo, now = nowProvider)
        val computeMonthlySummary =
            ComputeMonthlySummaryUseCase(
                budgetRepository = budgetRepo,
                expenseRepository = expenseRepo,
                scheduleRepository = scheduleRepo,
                incomeRepository = incomeRepo,
                plannedIncomeRepository = plannedIncomeRepo,
                now = nowProvider,
            )
        val computeCashFlowForecast =
            ComputeCashFlowForecastUseCase(
                budgetRepository = budgetRepo,
                scheduleRepository = scheduleRepo,
                recurringExpenseRepository = recurringRepo,
                expenseRepository = expenseRepo,
                incomeRepository = incomeRepo,
                plannedIncomeRepository = plannedIncomeRepo,
            )
        val aiClient = OpenAiCompatibleProviderClient()
        val advisorService =
            OpenAiCompatibleAdvisorService(
                settingsRepository = settingsRepo,
                secretStore = secretStore,
                conversationRepository = conversationRepo,
                providerProfileRepository = profileRepo,
                providerClient = aiClient,
            )
        val imageImportService =
            DefaultImageImportService(
                imageSourceService = UnsupportedImageSourceService(),
                providerProfileRepository = profileRepo,
                secretStore = secretStore,
                aiProviderClient = aiClient,
                importRepository = importRepo,
                candidateRepository = candidateRepo,
                approvalRepository = approvalRepo,
                categoryRepository = categoryRepo,
                settingsRepository = settingsRepo,
                now = nowProvider,
            )
        val coordinator =
            PersistentRuntimeCoordinator(
                advisorService = advisorService,
                imageImportService = imageImportService,
                automaticDetectionService = UnsupportedAutomaticTransactionDetectionService(),
                providerProfileRepository = profileRepo,
                advisorSecretStore = secretStore,
                localDataMaintenanceRepository = maintenanceRepo,
                seedDataInitializer = seedDataInitializer,
            )
        val capturingSheetsClient = CapturingGoogleSheetsClient()
        val sheetsService =
            DefaultGoogleSheetsSyncService(
                googleAuthSyncService = FakeSignedInGoogleAuthService(),
                settingsRepository = settingsRepo,
                expenseRepository = expenseRepo,
                incomeRepository = incomeRepo,
                categoryRepository = categoryRepo,
                creditCardRepository = cardRepo,
                subscriptionRepository = subscriptionRepo,
                installmentRepository = installmentRepo,
                budgetRepository = budgetRepo,
                computeMonthlySummaryUseCase = computeMonthlySummary,
                computeCashFlowForecastUseCase = computeCashFlowForecast,
                savingsRepository = savingsRepo,
                sheetsClient = capturingSheetsClient,
                now = nowProvider,
            )
        val store =
            MainStore(
                seedDataInitializer = seedDataInitializer,
                categoryRepository = categoryRepo,
                budgetRepository = budgetRepo,
                expenseRepository = expenseRepo,
                incomeRepository = incomeRepo,
                creditCardRepository = cardRepo,
                recurringExpenseRepository = recurringRepo,
                subscriptionRepository = subscriptionRepo,
                installmentRepository = installmentRepo,
                scheduleRepository = scheduleRepo,
                settingsRepository = settingsRepo,
                googleAuthSyncService = FakeSignedInGoogleAuthService(),
                googleSheetsSyncService = sheetsService,
                openFinanceSyncService = null,
                appUpdateService = NoOpAppUpdateService(),
                advisorService = advisorService,
                ledgerExportService = UnsupportedLedgerExportService(),
                persistentRuntimeCoordinator = coordinator,
                createBudgetMonthUseCase = CreateBudgetMonthUseCase(budgetRepo),
                setBudgetAllocationsUseCase = SetBudgetAllocationsUseCase(budgetRepo),
                addOrUpdateExpenseUseCase = AddOrUpdateExpenseUseCase(expenseRepo),
                deleteExpenseUseCase = DeleteExpenseUseCase(expenseRepo),
                upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subscriptionRepo, scheduleRepo),
                createInstallmentPlanUseCase = CreateInstallmentPlanUseCase(installmentRepo, scheduleRepo),
                markSchedulePaidUseCase = MarkSchedulePaidUseCase(commitmentPaymentRepo),
                computeMonthlySummaryUseCase = computeMonthlySummary,
                computeCashFlowForecastUseCase = computeCashFlowForecast,
                handleMonthRolloverUseCase = HandleMonthRolloverUseCase(budgetRepo, expenseRepo, recurringRepo),
                savingsRepository = savingsRepo,
                openFinanceRepository = openFinanceRepo,
                plannedExpenseRepository = plannedExpenseRepo,
                plannedIncomeRepository = plannedIncomeRepo,
                nowProvider = nowProvider,
            )
        return TestEnv(
            now = now,
            driver = driver,
            store = store,
            settingsRepo = settingsRepo,
            categoryRepo = categoryRepo,
            cardRepo = cardRepo,
            expenseRepo = expenseRepo,
            incomeRepo = incomeRepo,
            scheduleRepo = scheduleRepo,
            sheetsService = sheetsService,
            sheetsClient = capturingSheetsClient,
        )
    }

    private class TestEnv(
        val now: Instant,
        val driver: SqlDriver,
        val store: MainStore,
        val settingsRepo: SqlSettingsRepository,
        val categoryRepo: SqlCategoryRepository,
        val cardRepo: SqlCreditCardRepository,
        val expenseRepo: SqlExpenseRepository,
        val incomeRepo: SqlIncomeRepository,
        val scheduleRepo: SqlScheduleRepository,
        val sheetsService: DefaultGoogleSheetsSyncService,
        val sheetsClient: CapturingGoogleSheetsClient,
    ) {
        suspend fun syncSheetsAndCapture(): GoogleSheetsWorkbookSnapshot? {
            sheetsService.syncNow(languageCode = "pt", interactive = false)
            return sheetsClient.lastWorkbook
        }

        fun close() {
            store.close()
            driver.close()
        }
    }
}

private class CapturingGoogleSheetsClient : GoogleSheetsWorkbookTransport {
    var lastWorkbook: GoogleSheetsWorkbookSnapshot? = null

    override suspend fun syncWorkbook(
        accessToken: String,
        existingSpreadsheetId: String?,
        workbook: GoogleSheetsWorkbookSnapshot,
    ): SyncedSpreadsheetInfo {
        lastWorkbook = workbook
        return SyncedSpreadsheetInfo(
            spreadsheetId = existingSpreadsheetId ?: "sheet-test",
            spreadsheetUrl = "https://docs.google.com/spreadsheets/d/sheet-test",
        )
    }
}

private class FakeSignedInGoogleAuthService : GoogleAuthSyncService {
    override val state: StateFlow<GoogleSyncState> =
        MutableStateFlow(GoogleSyncState(isAvailable = true, isSignedIn = true))

    override suspend fun initialize() = Unit

    override suspend fun signIn() = Unit

    override suspend fun signOut() = Unit

    override suspend fun syncNow() = Unit

    override suspend fun restoreFromCloud(overwriteLocal: Boolean) = Unit

    override suspend fun getAccessToken(interactive: Boolean): String = "test-token"
}

private class InMemorySecretStore : AdvisorSecretStore {
    private val map = mutableMapOf<String, String>()

    override suspend fun readApiKey(): String? = map["default"]

    override suspend fun writeApiKey(apiKey: String) {
        map["default"] = apiKey
    }

    override suspend fun clearApiKey() {
        map.remove("default")
    }

    override suspend fun readApiKey(profileId: String): String? = map[profileId]

    override suspend fun writeApiKey(
        profileId: String,
        apiKey: String,
    ) {
        map[profileId] = apiKey
    }

    override suspend fun clearApiKey(profileId: String) {
        map.remove(profileId)
    }

    override suspend fun clearAllApiKeys() {
        map.clear()
    }
}
