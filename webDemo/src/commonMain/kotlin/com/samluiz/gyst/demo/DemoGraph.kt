package com.samluiz.gyst.demo

import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.ImageImportService
import com.samluiz.gyst.domain.service.NoOpAppUpdateService
import com.samluiz.gyst.domain.service.NoOpGoogleAuthSyncService
import com.samluiz.gyst.domain.service.StatementImportService
import com.samluiz.gyst.domain.service.UnsupportedAutomaticTransactionDetectionService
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
import com.samluiz.gyst.presentation.AppNavigator
import com.samluiz.gyst.presentation.MainStore
import com.samluiz.gyst.presentation.PersistentRuntimeCoordinator
import org.koin.core.module.Module
import org.koin.dsl.module

/** The app's real store and use cases, wired to [ledger] and to offline integrations. */
internal class DemoGraph(
    val ledger: InMemoryLedger,
) {
    val navigator = AppNavigator()
    val store: MainStore = createStore()

    /** Everything `GystRoot` resolves through Koin. */
    fun module(): Module =
        module {
            single { store }
            single { navigator }
            single<ImageImportService> { OfflineImageImport }
            single<StatementImportService> { OfflineStatementImport }
            single<OpenFinanceSyncService> { OfflineOpenFinance }
            single<AutomaticTransactionDetectionService> { UnsupportedAutomaticTransactionDetectionService() }
        }

    private fun createStore(): MainStore {
        val seedDataInitializer = SeedDataInitializer(ledger.categories, ledger.settings, ledger.budgets)
        return MainStore(
            seedDataInitializer = seedDataInitializer,
            categoryRepository = ledger.categories,
            budgetRepository = ledger.budgets,
            expenseRepository = ledger.expenses,
            incomeRepository = ledger.incomes,
            creditCardRepository = ledger.creditCards,
            recurringExpenseRepository = ledger.recurringExpenses,
            subscriptionRepository = ledger.subscriptions,
            installmentRepository = ledger.installments,
            scheduleRepository = ledger.schedule,
            settingsRepository = ledger.settings,
            googleAuthSyncService = NoOpGoogleAuthSyncService(),
            openFinanceSyncService = OfflineOpenFinance,
            appUpdateService = NoOpAppUpdateService(),
            advisorService = OfflineAdvisor,
            persistentRuntimeCoordinator =
                PersistentRuntimeCoordinator(
                    advisorService = OfflineAdvisor,
                    imageImportService = OfflineImageImport,
                    automaticDetectionService = UnsupportedAutomaticTransactionDetectionService(),
                    providerProfileRepository = OfflineProviderProfiles,
                    advisorSecretStore = OfflineSecretStore,
                    localDataMaintenanceRepository = OfflineMaintenance,
                    seedDataInitializer = seedDataInitializer,
                ),
            createBudgetMonthUseCase = CreateBudgetMonthUseCase(ledger.budgets),
            setBudgetAllocationsUseCase = SetBudgetAllocationsUseCase(ledger.budgets),
            addOrUpdateExpenseUseCase = AddOrUpdateExpenseUseCase(ledger.expenses),
            deleteExpenseUseCase = DeleteExpenseUseCase(ledger.expenses),
            upsertSubscriptionUseCase = UpsertSubscriptionUseCase(ledger.subscriptions, ledger.schedule),
            createInstallmentPlanUseCase = CreateInstallmentPlanUseCase(ledger.installments, ledger.schedule),
            markSchedulePaidUseCase = MarkSchedulePaidUseCase(ledger.commitmentPayments),
            computeMonthlySummaryUseCase =
                ComputeMonthlySummaryUseCase(
                    budgetRepository = ledger.budgets,
                    expenseRepository = ledger.expenses,
                    scheduleRepository = ledger.schedule,
                    incomeRepository = ledger.incomes,
                    plannedIncomeRepository = ledger.plannedIncomes,
                ),
            computeCashFlowForecastUseCase =
                ComputeCashFlowForecastUseCase(
                    budgetRepository = ledger.budgets,
                    scheduleRepository = ledger.schedule,
                    recurringExpenseRepository = ledger.recurringExpenses,
                    expenseRepository = ledger.expenses,
                    incomeRepository = ledger.incomes,
                    plannedIncomeRepository = ledger.plannedIncomes,
                ),
            handleMonthRolloverUseCase =
                HandleMonthRolloverUseCase(ledger.budgets, ledger.expenses, ledger.recurringExpenses),
            savingsRepository = ledger.savings,
            plannedExpenseRepository = ledger.plannedExpenses,
            plannedIncomeRepository = ledger.plannedIncomes,
        )
    }
}
