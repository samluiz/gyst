package com.samluiz.gyst.di

import com.samluiz.gyst.data.advisor.OpenAiCompatibleAdvisorService
import com.samluiz.gyst.data.advisor.OpenAiCompatibleProviderClient
import com.samluiz.gyst.data.importer.DefaultImageImportService
import com.samluiz.gyst.data.importer.DefaultStatementImportService
import com.samluiz.gyst.data.openfinance.DefaultOpenFinanceSyncService
import com.samluiz.gyst.data.openfinance.PluggyOpenFinanceClient
import com.samluiz.gyst.data.repository.*
import com.samluiz.gyst.data.sync.DefaultGoogleSheetsSyncService
import com.samluiz.gyst.data.sync.EncryptedConfigBackupManager
import com.samluiz.gyst.domain.openfinance.NoOpOpenFinanceActivityNotifier
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityNotifier
import com.samluiz.gyst.domain.openfinance.OpenFinanceProvider
import com.samluiz.gyst.domain.openfinance.OpenFinanceRepository
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.repository.*
import com.samluiz.gyst.domain.service.AdvisorService
import com.samluiz.gyst.domain.service.AiProviderClient
import com.samluiz.gyst.domain.service.GoogleSheetsSyncService
import com.samluiz.gyst.domain.service.ImageImportService
import com.samluiz.gyst.domain.service.StatementImportService
import com.samluiz.gyst.domain.usecase.*
import com.samluiz.gyst.presentation.AppNavigator
import com.samluiz.gyst.presentation.MainStore
import com.samluiz.gyst.presentation.PersistentRuntimeCoordinator
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.mp.KoinPlatformTools

private val sharedModule =
    module {
        single { DatabaseHolder(get()) }
        single { DatabaseRuntimeController(get()) }
        single { AppNavigator() }

        single<CategoryRepository> { SqlCategoryRepository(get()) }
        single<BudgetRepository> { SqlBudgetRepository(get()) }
        single<ExpenseRepository> { SqlExpenseRepository(get()) }
        single<IncomeRepository> { SqlIncomeRepository(get()) }
        single<CreditCardRepository> { SqlCreditCardRepository(get()) }
        single<RecurringExpenseRepository> { SqlRecurringExpenseRepository(get()) }
        single<SubscriptionRepository> { SqlSubscriptionRepository(get()) }
        single<InstallmentRepository> { SqlInstallmentRepository(get()) }
        single<PlannedExpenseRepository> { SqlPlannedExpenseRepository(get()) }
        single<PlannedIncomeRepository> { SqlPlannedIncomeRepository(get()) }
        single<ScheduleRepository> { SqlScheduleRepository(get()) }
        single<SettingsRepository> { SqlSettingsRepository(get()) }
        single<CommitmentPaymentRepository> { SqlCommitmentPaymentRepository(get()) }
        single<LocalDataMaintenanceRepository> { SqlLocalDataMaintenanceRepository(get()) }
        single<ProviderProfileRepository> { SqlProviderProfileRepository(get()) }
        single<ConversationRepository> { SqlConversationRepository(get()) }
        single<TransactionImportRepository> { SqlTransactionImportRepository(get()) }
        single<TransactionCandidateRepository> { SqlTransactionCandidateRepository(get()) }
        single<CandidateApprovalRepository> { SqlCandidateApprovalRepository(get()) }
        single<NotificationIngestionRepository> { SqlNotificationIngestionRepository(get()) }
        single<MonitoredApplicationRepository> { SqlMonitoredApplicationRepository(get()) }
        single<OpenFinanceRepository> { SqlOpenFinanceRepository(get()) }
        single<SavingsRepository> { SqlSavingsRepository(get()) }
        single<OpenFinanceProvider> { PluggyOpenFinanceClient() }
        single<OpenFinanceSyncService> {
            DefaultOpenFinanceSyncService(
                provider = get(),
                secretStore = get(),
                settingsRepository = get(),
                openFinanceRepository = get(),
                categoryRepository = get(),
                creditCardRepository = get(),
                expenseRepository = get(),
                incomeRepository = get(),
                scheduleRepository = get(),
                subscriptionRepository = get(),
                installmentRepository = get(),
                plannedExpenseRepository = get(),
                savingsRepository = get(),
                createInstallmentPlanUseCase = get(),
                upsertSubscriptionUseCase = get(),
                activityNotifier = getOrNull<OpenFinanceActivityNotifier>() ?: NoOpOpenFinanceActivityNotifier,
            )
        }
        single<AiProviderClient> { OpenAiCompatibleProviderClient() }
        single<ImageImportService> {
            DefaultImageImportService(
                imageSourceService = get(),
                providerProfileRepository = get(),
                secretStore = get(),
                aiProviderClient = get(),
                importRepository = get(),
                candidateRepository = get(),
                approvalRepository = get(),
                categoryRepository = get(),
                settingsRepository = get(),
            )
        }
        single<StatementImportService> {
            DefaultStatementImportService(
                filePicker = get(),
                categoryRepository = get(),
                expenseRepository = get(),
                incomeRepository = get(),
            )
        }
        single<AdvisorService> {
            OpenAiCompatibleAdvisorService(
                settingsRepository = get(),
                secretStore = get(),
                conversationRepository = get(),
                providerProfileRepository = get(),
                providerClient = get(),
                backgroundKeepAlive = getOrNull() ?: com.samluiz.gyst.domain.service.AdvisorBackgroundKeepAlive.NoOp,
            )
        }
        single {
            PersistentRuntimeCoordinator(
                advisorService = get(),
                imageImportService = get(),
                automaticDetectionService = get(),
                providerProfileRepository = get(),
                advisorSecretStore = get(),
                localDataMaintenanceRepository = get(),
                seedDataInitializer = get(),
            )
        }

        single { CreateBudgetMonthUseCase(get()) }
        single { SetBudgetAllocationsUseCase(get()) }
        single { AddOrUpdateExpenseUseCase(get()) }
        single { DeleteExpenseUseCase(get()) }
        single { ComputeMonthlySummaryUseCase(get(), get(), get(), get(), plannedIncomeRepository = get()) }
        single { ComputeCashFlowForecastUseCase(get(), get(), get(), get(), get(), plannedIncomeRepository = get()) }
        single { HandleMonthRolloverUseCase(get(), get(), get()) }
        single { UpsertSubscriptionUseCase(get(), get()) }
        single { CreateInstallmentPlanUseCase(get(), get()) }
        single { MarkSchedulePaidUseCase(get()) }
        single { SeedDataInitializer(get(), get(), get()) }
        single<GoogleSheetsSyncService> {
            DefaultGoogleSheetsSyncService(
                googleAuthSyncService = get(),
                settingsRepository = get(),
                expenseRepository = get(),
                incomeRepository = get(),
                categoryRepository = get(),
                creditCardRepository = get(),
                subscriptionRepository = get(),
                installmentRepository = get(),
                budgetRepository = get(),
                computeMonthlySummaryUseCase = get(),
                computeCashFlowForecastUseCase = get(),
                openFinanceSyncService = get(),
                savingsRepository = get(),
                scheduleRepository = get(),
                plannedExpenseRepository = get(),
            )
        }
        single {
            com.samluiz.gyst.domain.service.FinancialReminderRunner(
                settingsRepository = get(),
                expenseRepository = get(),
                categoryRepository = get(),
                creditCardRepository = get(),
                subscriptionRepository = get(),
                installmentRepository = get(),
                scheduleRepository = get(),
                plannedExpenseRepository = get(),
                plannedIncomeRepository = get(),
                savingsRepository = get(),
                openFinanceRepository = get(),
                openFinanceSyncService = get(),
                computeMonthlySummaryUseCase = get(),
                dispatcher =
                    getOrNull<com.samluiz.gyst.domain.service.FinancialReminderDispatcher>()
                        ?: com.samluiz.gyst.domain.service.UnsupportedFinancialReminderDispatcher(),
            )
        }
        single {
            EncryptedConfigBackupManager(
                settingsRepository = get(),
                providerProfileRepository = get(),
                secretStore = get(),
            )
        }
        single {
            MainStore(
                seedDataInitializer = get(),
                categoryRepository = get(),
                budgetRepository = get(),
                expenseRepository = get(),
                incomeRepository = get(),
                creditCardRepository = get(),
                recurringExpenseRepository = get(),
                subscriptionRepository = get(),
                installmentRepository = get(),
                scheduleRepository = get(),
                settingsRepository = get(),
                googleAuthSyncService = get(),
                googleSheetsSyncService = get(),
                openFinanceSyncService = get(),
                appUpdateService = get(),
                advisorService = get(),
                ledgerExportService = get(),
                persistentRuntimeCoordinator = get(),
                createBudgetMonthUseCase = get(),
                setBudgetAllocationsUseCase = get(),
                addOrUpdateExpenseUseCase = get(),
                deleteExpenseUseCase = get(),
                upsertSubscriptionUseCase = get(),
                createInstallmentPlanUseCase = get(),
                markSchedulePaidUseCase = get(),
                computeMonthlySummaryUseCase = get(),
                computeCashFlowForecastUseCase = get(),
                handleMonthRolloverUseCase = get(),
                savingsRepository = get(),
                openFinanceRepository = get(),
                plannedExpenseRepository = get(),
                plannedIncomeRepository = get(),
                encryptedConfigBackupManager = get(),
                reminderDispatcher =
                    getOrNull<com.samluiz.gyst.domain.service.FinancialReminderDispatcher>()
                        ?: com.samluiz.gyst.domain.service.UnsupportedFinancialReminderDispatcher(),
            )
        }
    }

fun initKoin(platformModule: Module) {
    if (KoinPlatformTools.defaultContext().getOrNull() != null) return
    startKoin {
        modules(sharedModule, platformModule)
    }
}
