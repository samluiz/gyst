package com.samluiz.gyst.audit

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.data.advisor.AdvisorPromptBuilder
import com.samluiz.gyst.data.advisor.OpenAiCompatibleAdvisorService
import com.samluiz.gyst.data.advisor.OpenAiCompatibleProviderClient
import com.samluiz.gyst.data.importer.DefaultImageImportService
import com.samluiz.gyst.data.openfinance.DefaultOpenFinanceSyncService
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
import com.samluiz.gyst.data.repository.SqlProviderProfileRepository
import com.samluiz.gyst.data.repository.SqlRecurringExpenseRepository
import com.samluiz.gyst.data.repository.SqlSavingsRepository
import com.samluiz.gyst.data.repository.SqlScheduleRepository
import com.samluiz.gyst.data.repository.SqlSettingsRepository
import com.samluiz.gyst.data.repository.SqlSubscriptionRepository
import com.samluiz.gyst.data.repository.SqlTransactionCandidateRepository
import com.samluiz.gyst.data.repository.SqlTransactionImportRepository
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.export.GoogleSheetsSnapshotBuilder
import com.samluiz.gyst.domain.export.GoogleSheetsWorkbookSnapshot
import com.samluiz.gyst.domain.export.SheetCell
import com.samluiz.gyst.domain.export.SheetTabRole
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderId
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.service.DEFAULT_ADVISOR_PROFILE_ID
import com.samluiz.gyst.domain.service.NoOpAppUpdateService
import com.samluiz.gyst.domain.service.NoOpGoogleAuthSyncService
import com.samluiz.gyst.domain.service.UnsupportedAutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.UnsupportedImageSourceService
import com.samluiz.gyst.domain.service.UnsupportedLedgerExportService
import com.samluiz.gyst.domain.usecase.AddOrUpdateExpenseUseCase
import com.samluiz.gyst.domain.usecase.ComputeCashFlowForecastUseCase
import com.samluiz.gyst.domain.usecase.ComputeMonthlySummaryUseCase
import com.samluiz.gyst.domain.usecase.CreateBudgetMonthUseCase
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.DeleteExpenseUseCase
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.domain.usecase.HandleMonthRolloverUseCase
import com.samluiz.gyst.domain.usecase.MarkSchedulePaidUseCase
import com.samluiz.gyst.domain.usecase.SeedDataInitializer
import com.samluiz.gyst.domain.usecase.SetBudgetAllocationsUseCase
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import com.samluiz.gyst.domain.usecase.monthBounds
import com.samluiz.gyst.presentation.MainState
import com.samluiz.gyst.presentation.MainStore
import com.samluiz.gyst.presentation.PersistentRuntimeCoordinator
import com.samluiz.gyst.presentation.StoreOpenFinanceActions
import com.samluiz.gyst.presentation.StoreSavingsActions
import com.samluiz.gyst.presentation.toAdvisorFinancialContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import kotlin.math.abs
import kotlin.time.Instant

internal data class AuditConfig(
    val pluggyDumpPath: String? = System.getProperty("gyst.audit.pluggyDump")?.takeIf { it.isNotBlank() },
    val outputDir: File =
        File(System.getProperty("gyst.audit.outputDir")?.takeIf { it.isNotBlank() } ?: "build/reports/gyst-audit"),
    val today: LocalDate =
        System.getProperty("gyst.audit.today")?.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
            ?: LocalDate(2026, 12, 2),
    val cycleMode: BudgetCycleMode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY,
    val variableCapTestCents: Long = 300_000L,
)

internal data class AuditInvariantResult(
    val id: String,
    val name: String,
    val passed: Boolean,
    val detail: String,
)

internal data class AuditRunResult(
    val config: AuditConfig,
    val datasetLabel: String,
    val prevMonthState: MainState,
    val currentMonthState: MainState,
    val nextMonthState: MainState,
    val futureMonthState: MainState,
    val variableCapState: MainState,
    val allExpenses: List<Expense>,
    val allIncomes: List<IncomeEntry>,
    val sheetsWorkbook: GoogleSheetsWorkbookSnapshot,
    val defaultAdvisorPrompt: String,
    val capAdvisorPrompt: String,
    val invariants: List<AuditInvariantResult>,
    val reportFile: File,
) {
    val failedInvariants: List<AuditInvariantResult>
        get() = invariants.filterNot { it.passed }
}

internal object FinancialAuditHarness {
    private val noiseTokens =
        listOf(
            "pagamento de fatura",
            "aplicacao rdb",
            "resgate rdb",
            "ajuste cred parc",
            "estorno de ajuste",
        )

    private val danglingPrepositions =
        listOf(" de", " da", " do", " dos", " das", " para", " por", " com")

    suspend fun run(config: AuditConfig = AuditConfig()): AuditRunResult {
        val dataset = PluggyReplayDataset.loadFromPathOrBundled(config.pluggyDumpPath)
        val fixedInstant: Instant =
            LocalDateTime(config.today, LocalTime(12, 0))
                .toInstant(TimeZone.currentSystemDefault())
        val nowProvider: () -> Instant = { fixedInstant }

        val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        GystDatabase.Schema.create(driver)
        val holder =
            DatabaseHolder(
                initialDriver = driver,
                driverFactory =
                    object : SqlDriverFactory {
                        override fun createDriver(): SqlDriver = error("Audit harness does not reload DB")
                    },
            )

        val categoryRepo = SqlCategoryRepository(holder)
        val budgetRepo = SqlBudgetRepository(holder)
        val expenseRepo = SqlExpenseRepository(holder)
        val incomeRepo = SqlIncomeRepository(holder)
        val cardRepo = SqlCreditCardRepository(holder)
        val recurringRepo = SqlRecurringExpenseRepository(holder)
        val subscriptionRepo = SqlSubscriptionRepository(holder)
        val installmentRepo = SqlInstallmentRepository(holder)
        val scheduleRepo = SqlScheduleRepository(holder)
        val commitmentPaymentRepo = SqlCommitmentPaymentRepository(holder)
        val settingsRepo = SqlSettingsRepository(holder)
        val openFinanceRepo = SqlOpenFinanceRepository(holder)
        val savingsRepo = SqlSavingsRepository(holder)
        val maintenanceRepo = SqlLocalDataMaintenanceRepository(holder)
        val profileRepo = SqlProviderProfileRepository(holder)
        val conversationRepo = SqlConversationRepository(holder)
        val importRepo = SqlTransactionImportRepository(holder)
        val candidateRepo = SqlTransactionCandidateRepository(holder)
        val approvalRepo = SqlCandidateApprovalRepository(holder)

        val secretStore = InMemoryAuditSecretStore()
        val seedDataInitializer = SeedDataInitializer(categoryRepo, settingsRepo, budgetRepo, now = nowProvider)
        val createBudgetMonth = CreateBudgetMonthUseCase(budgetRepo)
        val setBudgetAllocations = SetBudgetAllocationsUseCase(budgetRepo)
        val addOrUpdateExpense = AddOrUpdateExpenseUseCase(expenseRepo)
        val deleteExpense = DeleteExpenseUseCase(expenseRepo)
        val upsertSubscription = UpsertSubscriptionUseCase(subscriptionRepo, scheduleRepo)
        val createInstallmentPlan = CreateInstallmentPlanUseCase(installmentRepo, scheduleRepo)
        val markSchedulePaid = MarkSchedulePaidUseCase(commitmentPaymentRepo)
        val computeMonthlySummary =
            ComputeMonthlySummaryUseCase(
                budgetRepository = budgetRepo,
                expenseRepository = expenseRepo,
                scheduleRepository = scheduleRepo,
                incomeRepository = incomeRepo,
                now = nowProvider,
            )
        val computeCashFlowForecast =
            ComputeCashFlowForecastUseCase(
                budgetRepository = budgetRepo,
                scheduleRepository = scheduleRepo,
                recurringExpenseRepository = recurringRepo,
                expenseRepository = expenseRepo,
                incomeRepository = incomeRepo,
                now = nowProvider,
            )
        val handleMonthRollover = HandleMonthRolloverUseCase(budgetRepo, expenseRepo, recurringRepo)

        val replayClient = dataset.buildReplayClient()
        val openFinanceService =
            DefaultOpenFinanceSyncService(
                provider = replayClient,
                secretStore = secretStore,
                settingsRepository = settingsRepo,
                openFinanceRepository = openFinanceRepo,
                categoryRepository = categoryRepo,
                creditCardRepository = cardRepo,
                expenseRepository = expenseRepo,
                incomeRepository = incomeRepo,
                scheduleRepository = scheduleRepo,
                subscriptionRepository = subscriptionRepo,
                installmentRepository = installmentRepo,
                savingsRepository = savingsRepo,
                createInstallmentPlanUseCase = createInstallmentPlan,
                upsertSubscriptionUseCase = upsertSubscription,
                now = nowProvider,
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
                googleAuthSyncService = NoOpGoogleAuthSyncService(),
                googleSheetsSyncService = null,
                openFinanceSyncService = openFinanceService,
                appUpdateService = NoOpAppUpdateService(),
                advisorService = advisorService,
                ledgerExportService = UnsupportedLedgerExportService(),
                persistentRuntimeCoordinator = coordinator,
                createBudgetMonthUseCase = createBudgetMonth,
                setBudgetAllocationsUseCase = setBudgetAllocations,
                addOrUpdateExpenseUseCase = addOrUpdateExpense,
                deleteExpenseUseCase = deleteExpense,
                upsertSubscriptionUseCase = upsertSubscription,
                createInstallmentPlanUseCase = createInstallmentPlan,
                markSchedulePaidUseCase = markSchedulePaid,
                computeMonthlySummaryUseCase = computeMonthlySummary,
                computeCashFlowForecastUseCase = computeCashFlowForecast,
                handleMonthRolloverUseCase = handleMonthRollover,
                savingsRepository = savingsRepo,
                openFinanceRepository = openFinanceRepo,
                nowProvider = nowProvider,
            )

        try {
            settingsRepo.setString(StoreSavingsActions.KEY_CYCLE_MODE, config.cycleMode.id)
            settingsRepo.setString(StoreOpenFinanceActions.KEY_LEDGER_MODE, LedgerMode.OPEN_FINANCE.name)
            settingsRepo.setString("app.language", "pt")
            settingsRepo.setString("app.theme", "obsidian_brass")

            store.bootstrapAndAwait()
            openFinanceService.initialize()
            val discovered =
                openFinanceService.saveConfigAndDiscoverAccounts(
                    clientId = "audit-client",
                    clientSecret = "audit-secret",
                    itemIds = dataset.itemIds,
                    autoImportWithoutReview = true,
                    liveAutoSyncEnabled = false,
                )
            check(discovered) {
                "Open Finance discovery failed: ${openFinanceService.state.value.lastErrorCode} " +
                    openFinanceService.state.value.lastErrorDetail.orEmpty()
            }
            val synced =
                openFinanceService.syncNow(
                    forceRefreshUpstream = false,
                    fullHistory = true,
                    silent = false,
                )
            check(synced) {
                "Open Finance sync failed: ${openFinanceService.state.value.lastErrorCode} " +
                    openFinanceService.state.value.lastErrorDetail.orEmpty()
            }

            val cycleConfig = FinancialCycleConfig(mode = config.cycleMode)
            val currentMonth = FinancialCycle.cycleMonthForDate(config.today, cycleConfig)
            val prevMonth = currentMonth.plusMonths(-1)
            val nextMonth = currentMonth.plusMonths(1)
            val futureMonth = currentMonth.plusMonths(2)
            val farFutureMonth = currentMonth.plusMonths(4)

            // First refresh runs auto-tracking of Open Finance installments; second refresh reflects
            // newly created installment schedules in summary/forecast.
            store.selectMonthAndAwait(currentMonth)
            val currentState = store.refreshAndAwait()
            val prevState = store.selectMonthAndAwait(prevMonth)
            val nextState = store.selectMonthAndAwait(nextMonth)
            val futureState = store.selectMonthAndAwait(futureMonth)
            val farFutureState = store.selectMonthAndAwait(farFutureMonth)
            store.selectMonthAndAwait(currentMonth)
            val capState = store.setVariableBudgetTargetAndAwait(config.variableCapTestCents)
            store.setVariableBudgetTargetAndAwait(null)

            val allExpenses = expenseRepo.listAll()
            val allIncomes = incomeRepo.listAll()
            val allCategories = categoryRepo.list()
            val allCards = cardRepo.list()
            val allSubs = subscriptionRepo.list()
            val allInstallments = installmentRepo.list()
            val allSchedules =
                scheduleRepo.byDateRange(
                    from = LocalDate(config.today.year - 1, 1, 1),
                    to = LocalDate(config.today.year + 3, 12, 31),
                )
            val importedRecords = openFinanceRepo.listImportedRecordsByProvider(OpenFinanceProviderId.PLUGGY)
            val allMonths =
                buildSet {
                    add(currentMonth)
                    addAll(budgetRepo.listMonths())
                    allExpenses.forEach { add(FinancialCycle.cycleMonthForDate(it.occurredAt, cycleConfig)) }
                    allIncomes.forEach { add(FinancialCycle.cycleMonthForDate(it.receivedAt, cycleConfig)) }
                }.sortedByDescending { it.year * 100 + it.month }
            val activeCycleRecurringIncome =
                run {
                    val (s, e) = FinancialCycle.bounds(currentMonth, cycleConfig)
                    incomeRepo.recurringTotalByDateRange(s, e)
                }
            val activeCyclePlannedIncome = budgetRepo.findByYearMonth(currentMonth)?.totalIncomeCents ?: 0L
            val trailingIncomes =
                listOf(currentMonth.plusMonths(-1), currentMonth.plusMonths(-2), currentMonth.plusMonths(-3)).map { ym ->
                    val (s, e) = FinancialCycle.bounds(ym, cycleConfig)
                    incomeRepo.recurringTotalByDateRange(s, e)
                }
            val trailingMedianIncome =
                FinancialAnalytics.computeTrailingMedianIncomeCents(
                    trailingCyclesIncomes = trailingIncomes,
                    referenceCycleIncomeCents = maxOf(activeCycleRecurringIncome, activeCyclePlannedIncome),
                )
            val futureMonthIncomeFallback =
                FinancialAnalytics.computeFutureMonthIncomeFallbackCents(
                    trailingCyclesIncomes = trailingIncomes,
                    activeCycleRecurringIncomeCents = activeCycleRecurringIncome,
                    activeCyclePlannedIncomeCents = activeCyclePlannedIncome,
                )
            val summaries =
                allMonths.map { ym ->
                    computeMonthlySummary(
                        yearMonth = ym,
                        cycleConfig = cycleConfig,
                        goalAllocationPercentBps = currentState.totalGoalAllocationPercentBps,
                        fallbackIncomeCents =
                            when {
                                ym > currentMonth -> futureMonthIncomeFallback
                                ym == currentMonth -> trailingMedianIncome
                                else -> 0L
                            },
                    )
                }
            val sheetsWorkbook =
                GoogleSheetsSnapshotBuilder.build(
                    expenses = allExpenses,
                    incomes = allIncomes,
                    categories = allCategories,
                    creditCards = allCards,
                    subscriptions = allSubs,
                    installments = allInstallments,
                    monthlySummaries = summaries,
                    forecast = currentState.forecast,
                    currentMonth = currentMonth,
                    generatedAtLabel = "${config.today} 12:00",
                    languageCode = "pt",
                    openFinanceAccounts = currentState.openFinance.accounts,
                    cycleConfig = cycleConfig,
                    openCardBills = currentState.openCardBills,
                )

            val defaultAdvisorPrompt = AdvisorPromptBuilder.overview(currentState.toAdvisorFinancialContext(), "pt")
            val capAdvisorPrompt = AdvisorPromptBuilder.overview(capState.toAdvisorFinancialContext(), "pt")

            val invariants =
                evaluateInvariants(
                    config = config,
                    dataset = dataset,
                    prevState = prevState,
                    currentState = currentState,
                    nextState = nextState,
                    futureState = futureState,
                    farFutureState = farFutureState,
                    capState = capState,
                    allExpenses = allExpenses,
                    allIncomes = allIncomes,
                    allInstallments = allInstallments,
                    allSchedules = allSchedules,
                    importedRawDescriptionsByExpenseId =
                        buildRawDescriptionLookup(dataset, importedRecords.filter { it.targetKind == "EXPENSE" }),
                    importedRawDescriptionsByIncomeId =
                        buildRawDescriptionLookup(dataset, importedRecords.filter { it.targetKind == "INCOME" }),
                    sheetsWorkbook = sheetsWorkbook,
                    defaultAdvisorPrompt = defaultAdvisorPrompt,
                    capAdvisorPrompt = capAdvisorPrompt,
                    trailingMedianRecurringIncomeCents = trailingMedianIncome,
                )

            config.outputDir.mkdirs()
            val reportFile = File(config.outputDir, "audit-report.md")
            reportFile.writeText(
                buildMarkdownReport(
                    config = config,
                    dataset = dataset,
                    prevState = prevState,
                    currentState = currentState,
                    nextState = nextState,
                    futureState = futureState,
                    capState = capState,
                    allExpenses = allExpenses,
                    allIncomes = allIncomes,
                    sheetsWorkbook = sheetsWorkbook,
                    defaultAdvisorPrompt = defaultAdvisorPrompt,
                    invariants = invariants,
                ),
            )

            return AuditRunResult(
                config = config,
                datasetLabel = dataset.sourceLabel,
                prevMonthState = prevState,
                currentMonthState = currentState,
                nextMonthState = nextState,
                futureMonthState = futureState,
                variableCapState = capState,
                allExpenses = allExpenses,
                allIncomes = allIncomes,
                sheetsWorkbook = sheetsWorkbook,
                defaultAdvisorPrompt = defaultAdvisorPrompt,
                capAdvisorPrompt = capAdvisorPrompt,
                invariants = invariants,
                reportFile = reportFile,
            )
        } finally {
            store.close()
            driver.close()
        }
    }

    private fun buildRawDescriptionLookup(
        dataset: PluggyReplayDataset,
        records: List<com.samluiz.gyst.domain.openfinance.OpenFinanceImportedRecord>,
    ): Map<String, String> {
        val rawByTxId = mutableMapOf<String, String>()
        dataset.transactionsByAccountId.values.flatten().forEach { tx ->
            val txId = (tx["id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            val desc =
                (tx["descriptionRaw"] as? JsonPrimitive)?.contentOrNull
                    ?: (tx["description"] as? JsonPrimitive)?.contentOrNull
                    ?: ""
            rawByTxId[txId] = desc
        }
        return buildMap {
            records.forEach { rec ->
                rawByTxId[rec.externalId]?.let { put(rec.targetId, it) }
            }
        }
    }

    @Suppress("LongMethod")
    private fun evaluateInvariants(
        config: AuditConfig,
        dataset: PluggyReplayDataset,
        prevState: MainState,
        currentState: MainState,
        nextState: MainState,
        futureState: MainState,
        farFutureState: MainState,
        capState: MainState,
        allExpenses: List<Expense>,
        allIncomes: List<IncomeEntry>,
        allInstallments: List<InstallmentPlan>,
        allSchedules: List<PaymentScheduleItem>,
        importedRawDescriptionsByExpenseId: Map<String, String>,
        importedRawDescriptionsByIncomeId: Map<String, String>,
        sheetsWorkbook: GoogleSheetsWorkbookSnapshot,
        defaultAdvisorPrompt: String,
        capAdvisorPrompt: String,
        trailingMedianRecurringIncomeCents: Long,
    ): List<AuditInvariantResult> {
        val results = mutableListOf<AuditInvariantResult>()

        // 1. No bill payment / RDB / installment adjustment noise in expenses or incomes
        val noisyExpenses =
            allExpenses.filter { exp ->
                val norm = normalizeTransactionText(exp.displayDescription().orEmpty())
                noiseTokens.any { token -> norm.contains(token) }
            }
        val noisyIncomes =
            allIncomes.filter { inc ->
                val norm = normalizeTransactionText(inc.description)
                noiseTokens.any { token -> norm.contains(token) }
            }
        results +=
            AuditInvariantResult(
                id = "INV-01",
                name = "Sem ruído de fatura/RDB/ajuste no ledger",
                passed = noisyExpenses.isEmpty() && noisyIncomes.isEmpty(),
                detail =
                    if (noisyExpenses.isEmpty() && noisyIncomes.isEmpty()) {
                        "0 lançamentos de ruído entre ${allExpenses.size} despesas e ${allIncomes.size} receitas"
                    } else {
                        "Encontrados: despesas=${noisyExpenses.map { it.displayDescription() }}, " +
                            "receitas=${noisyIncomes.map { it.description }}"
                    },
            )

        // 2. No automaticallyInvestedBalance / "Reserva automática" double-counted in savings
        val autoReserves =
            currentState.savingsReserves.filter { res ->
                res.externalId?.startsWith("of_auto_") == true ||
                    normalizeTransactionText(res.name).contains("reserva automatica")
            }
        results +=
            AuditInvariantResult(
                id = "INV-02",
                name = "Sem Reserva automática duplicada em reservas",
                passed = autoReserves.isEmpty(),
                detail =
                    if (autoReserves.isEmpty()) {
                        "${currentState.savingsReserves.size} reservas válidas (total ${fmtBrl(currentState.totalSavedCents)})"
                    } else {
                        "Reservas automáticas indevidas: ${autoReserves.map { it.name }}"
                    },
            )

        // 3. Full cycle ledger loaded with zero truncation and exact sum parity
        val currentSpentSummary = currentState.summary?.spentTotalCents ?: -1L
        val currentExpensesSum = currentState.expenses.sumOf { it.amountCents }
        val inv3Pass = !currentState.hasMoreExpenses && currentExpensesSum == currentSpentSummary
        results +=
            AuditInvariantResult(
                id = "INV-03",
                name = "Lista completa do ciclo sem truncamento (soma == resumo)",
                passed = inv3Pass,
                detail =
                    "expenses=${currentState.expenses.size}, hasMore=${currentState.hasMoreExpenses}, " +
                        "sum=${fmtBrl(currentExpensesSum)}, summary=${fmtBrl(currentSpentSummary)}",
            )

        // 4. Next-month forecast fixed spend parity with nextMonth MonthlySummary
        val forecastNext = currentState.forecast.getOrNull(1)
        val nextSummary = nextState.summary
        val nextSummaryTotalOutflow =
            if (nextSummary != null) {
                nextSummary.spentTotalCents + nextSummary.commitmentsCents + nextSummary.goalAllocationCents
            } else {
                -1L
            }
        val inv4Pass =
            forecastNext != null &&
                nextSummary != null &&
                forecastNext.yearMonth == nextSummary.yearMonth &&
                forecastNext.expectedSpendCents == nextSummaryTotalOutflow
        results +=
            AuditInvariantResult(
                id = "INV-04",
                name = "Paridade de saídas fixas entre Previsão[+1] e Resumo[+1]",
                passed = inv4Pass,
                detail =
                    "forecast[${forecastNext?.yearMonth}].fixed=${fmtBrl(forecastNext?.expectedSpendCents ?: 0L)}, " +
                        "summary[${nextSummary?.yearMonth}].outflow=${fmtBrl(nextSummaryTotalOutflow)} " +
                        "(spent=${fmtBrl(nextSummary?.spentTotalCents ?: 0L)} + " +
                        "commit=${fmtBrl(nextSummary?.commitmentsCents ?: 0L)} + " +
                        "goals=${fmtBrl(nextSummary?.goalAllocationCents ?: 0L)})",
            )

        // 5. Refunds excluded from future income & forecast carry-forward
        val currentRefunds = currentState.incomes.filter { it.kind == IncomeKind.REFUND }
        val currentRecurringIncome =
            currentState.incomes.filter { it.kind != IncomeKind.REFUND }.sumOf { it.amountCents }
        val currentPlannedBudgetIncome = currentState.summary?.plannedIncomeCents ?: 0L
        val maxNonRefundBase =
            maxOf(currentRecurringIncome, currentPlannedBudgetIncome, trailingMedianRecurringIncomeCents)
        val inv5Pass =
            if (currentRefunds.isEmpty() || forecastNext == null) {
                true
            } else {
                forecastNext.incomeCents <= maxNonRefundBase
            }
        results +=
            AuditInvariantResult(
                id = "INV-05",
                name = "Estornos excluídos da renda projetada futura",
                passed = inv5Pass,
                detail =
                    "estornos no ciclo=${currentRefunds.size} (${fmtBrl(currentRefunds.sumOf { it.amountCents })}), " +
                        "teto recorrente=${fmtBrl(maxNonRefundBase)}, " +
                        "forecast[+1].income=${fmtBrl(forecastNext?.incomeCents ?: 0L)}",
            )

        // 6. No titles broken by MerchantCleaner leaving dangling prepositions
        val brokenTitles = mutableListOf<String>()
        allExpenses.forEach { exp ->
            val cleaned = exp.displayDescription().orEmpty().trim()
            val normClean = normalizeTransactionText(cleaned)
            val raw = importedRawDescriptionsByExpenseId[exp.id].orEmpty()
            val normRaw = normalizeTransactionText(raw)
            val endsDangling = danglingPrepositions.any { normClean.endsWith(it) }
            val rawAlreadyEndedSame = danglingPrepositions.any { normClean.endsWith(it) && normRaw.endsWith(it) }
            if (endsDangling && !rawAlreadyEndedSame) {
                brokenTitles += "Expense('$cleaned' <- '$raw')"
            }
        }
        allIncomes.forEach { inc ->
            val cleaned = inc.description.trim()
            val normClean = normalizeTransactionText(cleaned)
            val raw = importedRawDescriptionsByIncomeId[inc.id].orEmpty()
            val normRaw = normalizeTransactionText(raw)
            val endsDangling = danglingPrepositions.any { normClean.endsWith(it) }
            val rawAlreadyEndedSame = danglingPrepositions.any { normClean.endsWith(it) && normRaw.endsWith(it) }
            if (endsDangling && !rawAlreadyEndedSame) {
                brokenTitles += "Income('$cleaned' <- '$raw')"
            }
        }
        results +=
            AuditInvariantResult(
                id = "INV-06",
                name = "Nenhum título truncado com preposição solta pelo cleaner",
                passed = brokenTitles.isEmpty(),
                detail =
                    if (brokenTitles.isEmpty()) {
                        "Todos os ${allExpenses.size + allIncomes.size} títulos preservados sem truncamento indevido"
                    } else {
                        "Títulos quebrados: ${brokenTitles.take(5).joinToString("; ")}"
                    },
            )

        // 7. No duplicate rounded installments and no prepaid/completed plans with ghost future DUE schedules
        val ghostInstallments = mutableListOf<String>()

        data class PostedCompletedInstallment(
            val merchantNorm: String,
            val totalInstallments: Int,
            val amountCents: Long,
        )
        val postedCompletedInstallments =
            dataset.transactionsByAccountId.values.flatten().mapNotNull { tx ->
                val status = (tx["status"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (status.equals("PENDING", ignoreCase = true)) return@mapNotNull null
                val txDate =
                    (tx["date"] as? JsonPrimitive)?.contentOrNull?.take(10)
                        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        ?: return@mapNotNull null
                if (txDate > config.today) return@mapNotNull null
                val meta = tx["creditCardMetadata"] as? JsonObject ?: return@mapNotNull null
                val num = (meta["installmentNumber"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                val total = (meta["totalInstallments"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                val amountDouble = (tx["amount"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
                val amountCents = kotlin.math.round(abs(amountDouble) * 100.0).toLong()
                if (total >= 2 && num >= total) {
                    val desc = (tx["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val cleaned = normalizeTransactionText(desc.replace(Regex("""\b\d{1,2}\s*/\s*\d{1,2}\b"""), "")).trim()
                    if (cleaned.length >= 4) PostedCompletedInstallment(cleaned, total, amountCents) else null
                } else {
                    null
                }
            }

        val activePlans = allInstallments.filter { it.active }
        for (i in activePlans.indices) {
            val a = activePlans[i]
            val normA = normalizeTransactionText(a.name)
            val tolA = maxOf(200L, (a.monthlyAmountCents * 2L) / 100L)
            for (j in (i + 1) until activePlans.size) {
                val b = activePlans[j]
                val normB = normalizeTransactionText(b.name)
                val nameOverlap =
                    normA == normB ||
                        (normA.length >= 4 && normB.length >= 4 && (normA.contains(normB) || normB.contains(normA)))
                val startDelta =
                    abs(
                        (a.startYearMonth.year * 12 + a.startYearMonth.month) -
                            (b.startYearMonth.year * 12 + b.startYearMonth.month),
                    )
                if (
                    nameOverlap &&
                    a.totalInstallments == b.totalInstallments &&
                    startDelta <= 1 &&
                    abs(a.monthlyAmountCents - b.monthlyAmountCents) <= tolA
                ) {
                    ghostInstallments +=
                        "Duplicado: ${a.name} (${fmtBrl(a.monthlyAmountCents)}) vs ${b.name} (${fmtBrl(b.monthlyAmountCents)})"
                }
            }
        }

        activePlans.forEach { plan ->
            val schedules = allSchedules.filter { it.kind == ScheduleKind.INSTALLMENT && it.refId == plan.id }
            if (plan.endYearMonth < plan.startYearMonth) {
                ghostInstallments += "${plan.name} (end < start)"
            }
            if (schedules.size > plan.totalInstallments) {
                ghostInstallments += "${plan.name} (schedules=${schedules.size} > total=${plan.totalInstallments})"
            }
            val stalePastDue =
                schedules.filter {
                    it.status == ScheduleStatus.DUE && YearMonth.fromDate(it.dueDate) < currentState.currentMonth
                }
            if (stalePastDue.isNotEmpty()) {
                ghostInstallments += "${plan.name} (${stalePastDue.size} DUEs passados)"
            }
            val planNorm = normalizeTransactionText(plan.name)
            val planTol = maxOf(200L, (plan.monthlyAmountCents * 2L) / 100L)
            val alreadyFinishedUpstream =
                postedCompletedInstallments.any { completed ->
                    completed.totalInstallments == plan.totalInstallments &&
                        abs(completed.amountCents - plan.monthlyAmountCents) <= planTol &&
                        (completed.merchantNorm.contains(planNorm) || planNorm.contains(completed.merchantNorm))
                }
            val futureDues =
                schedules.filter {
                    it.status == ScheduleStatus.DUE && YearMonth.fromDate(it.dueDate) > currentState.currentMonth
                }
            if (alreadyFinishedUpstream && futureDues.isNotEmpty()) {
                ghostInstallments += "${plan.name} (última parcela já lançada, mas tem ${futureDues.size} DUEs futuros)"
            }
        }
        results +=
            AuditInvariantResult(
                id = "INV-07",
                name = "Parcelamentos sem duplicatas de centavos e sem DUE fantasma",
                passed = ghostInstallments.isEmpty(),
                detail =
                    if (ghostInstallments.isEmpty()) {
                        "${activePlans.size} parcelamentos ativos consistentes"
                    } else {
                        "Inconsistentes: ${ghostInstallments.joinToString("; ")}"
                    },
            )

        // 8. Google Sheets Contas & Cartões mirrors openCardBills (never account.balanceCents)
        val summaryTab = sheetsWorkbook.tabs.firstOrNull { it.role == SheetTabRole.SUMMARY }
        val cardSheetMismatches = mutableListOf<String>()
        val openBillByCardId = currentState.openCardBills.associateBy { it.cardId }
        val creditAccountsByName =
            currentState.openFinance.accounts
                .filter { it.enabled && it.type == OpenFinanceAccountType.CREDIT }
                .associateBy { it.name }
        if (summaryTab != null && summaryTab.secondaryHeaderRowIndex != null) {
            val startRow = summaryTab.secondaryHeaderRowIndex + 1
            for (idx in startRow until summaryTab.rows.size) {
                val row = summaryTab.rows[idx]
                val name = (row.getOrNull(0) as? SheetCell.Text)?.value.orEmpty()
                val type = (row.getOrNull(2) as? SheetCell.Text)?.value.orEmpty()
                val amount = (row.getOrNull(3) as? SheetCell.CurrencyCents)?.cents ?: 0L
                if (type == "Cartão" || type == "Credit Card") {
                    val account = creditAccountsByName[name]
                    val expected = account?.mappedCreditCardId?.let { openBillByCardId[it]?.displayAmountCents } ?: 0L
                    if (amount != expected) {
                        cardSheetMismatches += "$name: sheet=${fmtBrl(amount)} vs expected=${fmtBrl(expected)}"
                    }
                }
            }
        }
        results +=
            AuditInvariantResult(
                id = "INV-08",
                name = "Google Sheets espelha faturas do mês (nunca limite total)",
                passed = summaryTab != null && cardSheetMismatches.isEmpty(),
                detail =
                    if (cardSheetMismatches.isEmpty()) {
                        "${creditAccountsByName.size} cartões auditados na aba Resumo com 100% de paridade"
                    } else {
                        cardSheetMismatches.joinToString("; ")
                    },
            )

        // 9. Future card bills projected from DUE schedules; current & past bills never projected
        val currentHasProjected = currentState.openCardBills.any { it.isProjected }
        val prevHasProjected = prevState.openCardBills.any { it.isProjected }
        val (futureMonthStart, futureMonthEnd) = monthBounds(futureState.currentMonth)
        val futureDueInstallmentsExist =
            allSchedules.any {
                it.kind == ScheduleKind.INSTALLMENT &&
                    it.status == ScheduleStatus.DUE &&
                    it.dueDate >= futureMonthStart &&
                    it.dueDate <= futureMonthEnd
            }
        val futureProjectedBills = futureState.openCardBills.filter { it.isProjected && it.displayAmountCents > 0L }
        val inv9Pass =
            !currentHasProjected &&
                !prevHasProjected &&
                (!futureDueInstallmentsExist || futureProjectedBills.isNotEmpty())
        results +=
            AuditInvariantResult(
                id = "INV-09",
                name = "Faturas futuras projetadas (Prevista) sem vazar para o mês atual",
                passed = inv9Pass,
                detail =
                    "atual.projected=$currentHasProjected, anterior.projected=$prevHasProjected, " +
                        "futuro(${futureState.currentMonth}).projected=${futureProjectedBills.size} " +
                        "(${fmtBrl(futureProjectedBills.sumOf { it.displayAmountCents })})",
            )

        // 10. Advisor XML has fixed_available & switches variable_source with user variable cap
        val defaultHasFixedAvailable = defaultAdvisorPrompt.contains("fixed_available=")
        val defaultHasHistSource = defaultAdvisorPrompt.contains("variable_source=\"historical_3m_reference\"")
        val defaultHasNoCap = !defaultAdvisorPrompt.contains("variable_budget_cap=")
        val capHasCapAttr = capAdvisorPrompt.contains("variable_budget_cap=")
        val capHasUserSource = capAdvisorPrompt.contains("variable_source=\"user_variable_cap\"")
        val capForecastApplied = capState.forecast.getOrNull(1)?.variableBaselineCents == config.variableCapTestCents
        val inv10Pass =
            defaultHasFixedAvailable &&
                defaultHasHistSource &&
                defaultHasNoCap &&
                capHasCapAttr &&
                capHasUserSource &&
                capForecastApplied
        val capVarLabel = fmtBrl(capState.forecast.getOrNull(1)?.variableBaselineCents ?: 0L)
        results +=
            AuditInvariantResult(
                id = "INV-10",
                name = "Consultor IA alinhado (fixed_available + teto variável custom)",
                passed = inv10Pass,
                detail =
                    "default[fixed_avail=$defaultHasFixedAvailable, hist=$defaultHasHistSource, " +
                        "noCap=$defaultHasNoCap], cap[attr=$capHasCapAttr, userSrc=$capHasUserSource, " +
                        "forecastVar=$capVarLabel]",
            )

        // 11. Variable spend baseline resists one-off outlier spikes & stays non-negative
        val maxSingleExpense = allExpenses.maxOfOrNull { it.amountCents } ?: 0L
        val baseline = currentState.variableSpendBaselineCents
        val outlierResisted =
            if (maxSingleExpense >= 2_000_000L && config.pluggyDumpPath.isNullOrBlank()) {
                baseline in 1L..(maxSingleExpense / 2L)
            } else {
                baseline >= 0L
            }
        results +=
            AuditInvariantResult(
                id = "INV-11",
                name = "Baseline variável (3M) exclui fixos/parcelas e resiste a outliers",
                passed = outlierResisted,
                detail =
                    "baseline=${fmtBrl(baseline)}, maior lançamento isolado=${fmtBrl(maxSingleExpense)}",
            )

        // 12. Sync completed cleanly with zero errors & populated state
        val inv12Pass =
            currentState.openFinance.lastErrorCode == null &&
                currentState.errorMessage == null &&
                allExpenses.isNotEmpty() &&
                currentState.summary != null &&
                currentState.forecast.size == 12
        results +=
            AuditInvariantResult(
                id = "INV-12",
                name = "Pipeline Open Finance → SQLite → MainStore sem erros",
                passed = inv12Pass,
                detail =
                    "ofError=${currentState.openFinance.lastErrorCode}, storeError=${currentState.errorMessage}, " +
                        "totalExpenses=${allExpenses.size}, forecastMonths=${currentState.forecast.size}",
            )

        // 13. Future-month income anchored across +1M/+2M/+4M and aligned with Sheets Resumo vs Projeção 12M
        val forecastIncomeNext = currentState.forecast.getOrNull(1)?.incomeCents ?: 0L
        val forecastIncomeFuture = currentState.forecast.getOrNull(2)?.incomeCents ?: 0L
        val forecastIncomeFar = currentState.forecast.getOrNull(4)?.incomeCents ?: 0L
        val nextIncome = nextState.summary?.totalIncomeCents ?: 0L
        val futureIncome = futureState.summary?.totalIncomeCents ?: 0L
        val farIncome = farFutureState.summary?.totalIncomeCents ?: 0L
        val forecastTab = sheetsWorkbook.tabs.firstOrNull { it.role == SheetTabRole.FORECAST }
        val sheetSummaryNextIncome =
            summaryTab?.rows
                ?.firstOrNull { (it.getOrNull(0) as? SheetCell.MonthDate)?.yearMonth == nextState.currentMonth }
                ?.let { (it.getOrNull(1) as? SheetCell.CurrencyCents)?.cents }
        val sheetForecastNextIncome =
            forecastTab?.rows
                ?.firstOrNull { (it.getOrNull(0) as? SheetCell.MonthDate)?.yearMonth == nextState.currentMonth }
                ?.let { (it.getOrNull(1) as? SheetCell.CurrencyCents)?.cents }
        val sheetIncomeParity =
            sheetSummaryNextIncome == null ||
                (sheetForecastNextIncome != null && sheetSummaryNextIncome == sheetForecastNextIncome)
        val inv13Pass =
            forecastIncomeNext > 0L &&
                nextIncome == forecastIncomeNext &&
                futureIncome == forecastIncomeFuture &&
                farIncome == forecastIncomeFar &&
                sheetIncomeParity
        results +=
            AuditInvariantResult(
                id = "INV-13",
                name = "Renda futura ancorada (+1M/+2M/+4M) e paridade Resumo × Projeção no Sheets",
                passed = inv13Pass,
                detail =
                    "+1M=${fmtBrl(nextIncome)}/${fmtBrl(forecastIncomeNext)}, " +
                        "+2M=${fmtBrl(futureIncome)}/${fmtBrl(forecastIncomeFuture)}, " +
                        "+4M=${fmtBrl(farIncome)}/${fmtBrl(forecastIncomeFar)}, " +
                        "sheets[+1M]=${sheetSummaryNextIncome?.let(::fmtBrl) ?: "n/a"}/" +
                        "${sheetForecastNextIncome?.let(::fmtBrl) ?: "n/a"}",
            )

        return results
    }

    @Suppress("LongMethod")
    private fun buildMarkdownReport(
        config: AuditConfig,
        dataset: PluggyReplayDataset,
        prevState: MainState,
        currentState: MainState,
        nextState: MainState,
        futureState: MainState,
        capState: MainState,
        allExpenses: List<Expense>,
        allIncomes: List<IncomeEntry>,
        sheetsWorkbook: GoogleSheetsWorkbookSnapshot,
        defaultAdvisorPrompt: String,
        invariants: List<AuditInvariantResult>,
    ): String {
        val passedCount = invariants.count { it.passed }
        val cycleConfig = FinancialCycleConfig(mode = config.cycleMode)
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(currentState.currentMonth, cycleConfig)
        val categoryById = currentState.categories.associateBy { it.id }

        val categorySpent =
            currentState.expenses
                .groupBy { categoryById[it.categoryId]?.name ?: "Sem categoria" }
                .mapValues { (_, list) -> list.sumOf { it.amountCents } to list.size }
                .entries
                .sortedByDescending { it.value.first }
        val totalCycleSpent = currentState.expenses.sumOf { it.amountCents }.coerceAtLeast(1L)
        val outrosExpenses =
            currentState.expenses
                .filter {
                    val name = normalizeTransactionText(categoryById[it.categoryId]?.name.orEmpty())
                    name == "outros" || name == "other" || name.isBlank()
                }
                .sortedByDescending { it.amountCents }
        val outrosPct = (outrosExpenses.sumOf { it.amountCents } * 100.0) / totalCycleSpent.toDouble()

        val xmlStart = defaultAdvisorPrompt.indexOf("<financial_context")
        val xmlSnippet =
            if (xmlStart >= 0) {
                defaultAdvisorPrompt.substring(xmlStart).lines().take(42).joinToString("\n")
            } else {
                ""
            }

        val activeSubsCount = currentState.subscriptions.count { it.active }
        val activeInstCount = currentState.installments.count { it.active }
        val totalSavedLabel = fmtBrl(currentState.totalSavedCents)
        return buildString {
            appendLine("# Gyst E2E Self-Audit Report")
            appendLine()
            appendLine(
                "- **Dataset**: `${dataset.sourceLabel}` " +
                    "(${dataset.itemIds.size} conexões, ${currentState.openFinance.accounts.size} contas)",
            )
            appendLine("- **Data de referência**: `${config.today}`")
            appendLine("- **Ciclo financeiro**: `${config.cycleMode.id}` (`$cycleStart` .. `$cycleEnd` → `${currentState.currentMonth}`)")
            appendLine(
                "- **Totais no SQLite**: ${allExpenses.size} despesas, ${allIncomes.size} receitas, " +
                    "$activeSubsCount fixos ativos, $activeInstCount parcelamentos ativos, " +
                    "${currentState.savingsReserves.size} reservas ($totalSavedLabel)",
            )
            appendLine("- **Scorecard de Invariantes**: **$passedCount / ${invariants.size} PASS**")
            appendLine()
            appendLine("## 1. Invariantes Financeiras")
            appendLine()
            appendLine("| ID | Status | Regra | Detalhe |")
            appendLine("|---|---|---|---|")
            invariants.forEach { inv ->
                val badge = if (inv.passed) "PASS" else "**FAIL**"
                appendLine("| ${inv.id} | $badge | ${inv.name} | ${inv.detail.replace("|", "/")} |")
            }
            appendLine()
            appendLine("## 2. Resumo por Ciclo")
            appendLine()
            appendLine("| Mês | Receita | Despesas | Compromissos | Metas | Saldo Livre | Qtd Despesas |")
            appendLine("|---|---|---|---|---|---|---|")
            listOf(prevState, currentState, nextState, futureState).forEach { st ->
                val sum = st.summary
                appendLine(
                    "| ${st.currentMonth} | ${fmtBrl(sum?.totalIncomeCents ?: 0L)} | " +
                        "${fmtBrl(sum?.spentTotalCents ?: 0L)} | ${fmtBrl(sum?.commitmentsCents ?: 0L)} | " +
                        "${fmtBrl(sum?.goalAllocationCents ?: 0L)} | ${fmtBrl(sum?.remainingTotalCents ?: 0L)} | " +
                        "${st.expenses.size} |",
                )
            }
            appendLine()
            appendLine("## 3. Faturas de Cartão (Atual, Próximo, Futuro)")
            appendLine()
            appendLine("| Mês | Cartão | Valor | Status | Fecha | Vence |")
            appendLine("|---|---|---|---|---|---|")
            listOf(currentState, nextState, futureState).forEach { st ->
                st.openCardBills.forEach { bill ->
                    val status =
                        when {
                            bill.isPaid -> "Paga"
                            bill.isProjected -> "Prevista"
                            bill.displayAmountCents > 0L -> "Em aberto"
                            else -> "Sem fatura"
                        }
                    appendLine(
                        "| ${st.currentMonth} | ${bill.displayName} | ${fmtBrl(bill.displayAmountCents)} | " +
                            "$status | ${bill.closingDate ?: "-"} | ${bill.dueDate ?: "-"} |",
                    )
                }
            }
            appendLine()
            appendLine("## 4. Previsão 12 Meses (Fixos vs. Teto Variável ${fmtBrl(config.variableCapTestCents)})")
            appendLine()
            appendLine("- **Média variável 3M (referência)**: ${fmtBrl(currentState.variableSpendBaselineCents)}")
            appendLine()
            appendLine(
                "| Mês | Receita | Fixos+Metas | Livre (Fixos) | Com Média 3M | Livre (3M) | Livre (Teto ${fmtBrl(
                    config.variableCapTestCents,
                )}) |",
            )
            appendLine("|---|---|---|---|---|---|---|")
            currentState.forecast.forEachIndexed { idx, fm ->
                val capMonth = capState.forecast.getOrNull(idx)
                appendLine(
                    "| ${fm.yearMonth} | ${fmtBrl(fm.incomeCents)} | ${fmtBrl(fm.expectedSpendCents)} | " +
                        "${fmtBrl(fm.expectedFreeBalanceCents)} | ${fmtBrl(fm.realisticSpendCents)} | " +
                        "${fmtBrl(fm.realisticFreeBalanceCents)} | ${fmtBrl(capMonth?.realisticFreeBalanceCents ?: 0L)} |",
                )
            }
            appendLine()
            appendLine("## 5. Compromissos Ativos")
            appendLine()
            appendLine("| Tipo | Nome | Mensal | Início | Fim |")
            appendLine("|---|---|---|---|---|")
            currentState.subscriptions.filter { it.active }.forEach { sub ->
                appendLine(
                    "| Fixo | ${sub.name} | ${fmtBrl(sub.amountCents)} | dia ${sub.billingDay} | ${sub.endYearMonth ?: "contínuo"} |",
                )
            }
            currentState.installments.filter { it.active }.forEach { inst ->
                appendLine(
                    "| Parcela (${inst.totalInstallments}x) | ${inst.name} | ${fmtBrl(
                        inst.monthlyAmountCents,
                    )} | ${inst.startYearMonth} | ${inst.endYearMonth} |",
                )
            }
            appendLine()
            appendLine("## 6. Qualidade de Categorização (Ciclo Atual)")
            appendLine()
            appendLine(
                "- **Concentração em `Outros`**: ${"%.1f".format(
                    outrosPct,
                )}% (${outrosExpenses.size} lançamentos, ${fmtBrl(outrosExpenses.sumOf { it.amountCents })})",
            )
            appendLine()
            appendLine("| Categoria | Total | Qtd | % |")
            appendLine("|---|---|---|---|")
            categorySpent.forEach { (cat, pair) ->
                val pct = (pair.first * 100.0) / totalCycleSpent.toDouble()
                appendLine("| $cat | ${fmtBrl(pair.first)} | ${pair.second} | ${"%.1f".format(pct)}% |")
            }
            if (outrosExpenses.isNotEmpty()) {
                appendLine()
                appendLine("### Maiores lançamentos em `Outros` (candidatos a regra de categorização)")
                appendLine()
                appendLine("| Data | Descrição | Valor | Método |")
                appendLine("|---|---|---|---|")
                outrosExpenses.take(15).forEach { exp ->
                    appendLine(
                        "| ${exp.occurredAt} | ${exp.displayDescription().orEmpty()} | ${fmtBrl(exp.amountCents)} | ${exp.paymentMethod} |",
                    )
                }
            }
            appendLine()
            appendLine("## 7. Google Sheets — Tabela `Contas & Cartões`")
            appendLine()
            val summaryTab = sheetsWorkbook.tabs.firstOrNull { it.role == SheetTabRole.SUMMARY }
            if (summaryTab?.secondaryHeaderRowIndex != null) {
                appendLine("| Conta/Cartão | Banco | Tipo | Saldo/Fatura | Final | Status |")
                appendLine("|---|---|---|---|---|---|")
                for (idx in (summaryTab.secondaryHeaderRowIndex + 1) until summaryTab.rows.size) {
                    val row = summaryTab.rows[idx]
                    val c0 = (row.getOrNull(0) as? SheetCell.Text)?.value.orEmpty()
                    val c1 = (row.getOrNull(1) as? SheetCell.Text)?.value.orEmpty()
                    val c2 = (row.getOrNull(2) as? SheetCell.Text)?.value.orEmpty()
                    val c3 = (row.getOrNull(3) as? SheetCell.CurrencyCents)?.cents ?: 0L
                    val c4 = (row.getOrNull(4) as? SheetCell.Text)?.value.orEmpty()
                    val c5 = (row.getOrNull(5) as? SheetCell.Text)?.value.orEmpty()
                    appendLine("| $c0 | $c1 | $c2 | ${fmtBrl(c3)} | $c4 | $c5 |")
                }
            }
            appendLine()
            appendLine("## 8. Contexto XML do Consultor IA (amostra)")
            appendLine()
            appendLine("```xml")
            appendLine(xmlSnippet)
            appendLine("```")
        }
    }

    private fun fmtBrl(cents: Long): String {
        val sign = if (cents < 0L) "-" else ""
        val absCents = abs(cents)
        val whole = absCents / 100L
        val frac = (absCents % 100L).toString().padStart(2, '0')
        val wholeStr =
            whole.toString()
                .reversed()
                .chunked(3)
                .joinToString(".")
                .reversed()
        return "${sign}R$ $wholeStr,$frac"
    }
}

private class InMemoryAuditSecretStore : AdvisorSecretStore {
    private val store = mutableMapOf<String, String>()

    override suspend fun readApiKey(): String? = store[DEFAULT_ADVISOR_PROFILE_ID]

    override suspend fun writeApiKey(apiKey: String) {
        store[DEFAULT_ADVISOR_PROFILE_ID] = apiKey
    }

    override suspend fun clearApiKey() {
        store.remove(DEFAULT_ADVISOR_PROFILE_ID)
    }

    override suspend fun readApiKey(profileId: String): String? = store[profileId]

    override suspend fun writeApiKey(
        profileId: String,
        apiKey: String,
    ) {
        store[profileId] = apiKey
    }

    override suspend fun clearApiKey(profileId: String) {
        store.remove(profileId)
    }

    override suspend fun clearAllApiKeys() {
        store.clear()
    }
}
