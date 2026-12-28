package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.BudgetAllocation
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinanceSettingKeys
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.GoalCategory
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.SubscriptionBillingMode
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.repository.BudgetRepository
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.LocalDataMaintenanceRepository
import com.samluiz.gyst.domain.repository.PlannedExpenseRepository
import com.samluiz.gyst.domain.repository.SavingsRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Populates an empty local database with a realistic Brazilian financial cycle for the
 * 10-second interactive Demo / Sandbox Mode, and cleanly wipes it when exiting demo mode.
 *
 * All money values are strictly integer [Long] cents and all cycle dates are resolved
 * through [FinancialCycle.bounds] and [FinancialCycle.cycleMonthForDate].
 */
class DemoSandboxSeeder(
    private val categoryRepository: CategoryRepository,
    private val budgetRepository: BudgetRepository,
    private val creditCardRepository: CreditCardRepository,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val installmentRepository: InstallmentRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val scheduleRepository: ScheduleRepository,
    private val savingsRepository: SavingsRepository,
    private val settingsRepository: SettingsRepository,
    private val plannedExpenseRepository: PlannedExpenseRepository? = null,
    private val localDataMaintenanceRepository: LocalDataMaintenanceRepository? = null,
    private val now: () -> Instant = { Clock.System.now() },
) {
    suspend fun isDemoMode(): Boolean = settingsRepository.getString(KEY_DEMO_MODE) == "true"

    /**
     * Seeds a complete Brazilian demo cycle into the local repositories and sets
     * [KEY_DEMO_MODE] = `"true"`.
     */
    suspend fun seedDemoData(
        referenceDate: LocalDate = now().toLocalDateTime(TimeZone.currentSystemDefault()).date,
        languageCode: String = "pt",
    ): YearMonth {
        val instant = now()
        val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
        val cycleMonth = FinancialCycle.cycleMonthForDate(referenceDate, cycleConfig)
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(cycleMonth, cycleConfig)

        // 1. Ensure default category catalog exists
        val existingCategories = categoryRepository.list()
        val missingCategories = DefaultCategoryCatalog.missingRecommendedCategories(existingCategories, languageCode)
        missingCategories.forEach { categoryRepository.upsert(it) }
        val categories = categoryRepository.list()
        val categoryIds = categories.mapTo(mutableSetOf()) { it.id }

        fun catOrFallback(preferred: String): String = preferred.takeIf { it in categoryIds } ?: categories.first().id

        // 2. Configure custom payday cycle (penultimate business day) & demo flag
        settingsRepository.setString(FinanceSettingKeys.CYCLE_MODE, BudgetCycleMode.PENULTIMATE_BUSINESS_DAY.id)
        settingsRepository.setString(KEY_DEMO_MODE, "true")
        settingsRepository.setString("app.onboarding_completed", "true")
        settingsRepository.setString("seeded", "true")
        settingsRepository.setString(SeedDataInitializer.KEY_CATEGORY_CATALOG_VERSION, SeedDataInitializer.CATEGORY_CATALOG_VERSION)

        // 3. Budget month & allocations
        val budgetMonth = budgetRepository.createOrUpdateMonth(cycleMonth, 850_000L)
        budgetRepository.setAllocations(
            budgetMonth.id,
            listOf(
                BudgetAllocation("demo_alloc_moradia", budgetMonth.id, catOrFallback("cat_moradia"), 220_000L),
                BudgetAllocation("demo_alloc_mercado", budgetMonth.id, catOrFallback("cat_mercado"), 110_000L),
                BudgetAllocation("demo_alloc_alimentacao", budgetMonth.id, catOrFallback("cat_alimentacao"), 65_000L),
                BudgetAllocation("demo_alloc_transporte", budgetMonth.id, catOrFallback("cat_transporte"), 45_000L),
                BudgetAllocation("demo_alloc_saude", budgetMonth.id, catOrFallback("cat_saude"), 30_000L),
                BudgetAllocation("demo_alloc_assinaturas", budgetMonth.id, catOrFallback("cat_assinaturas"), 35_000L),
                BudgetAllocation("demo_alloc_lazer", budgetMonth.id, catOrFallback("cat_lazer"), 40_000L),
                BudgetAllocation("demo_alloc_compras", budgetMonth.id, catOrFallback("cat_compras"), 80_000L),
            ),
        )

        // 4. Two Brazilian bank credit cards
        val nubankCard =
            CreditCard(
                id = CARD_NUBANK_ID,
                name = "Nubank Ultravioleta",
                closingDay = 25,
                dueDay = 2,
                active = true,
            )
        val interCard =
            CreditCard(
                id = CARD_INTER_ID,
                name = "Inter Black",
                closingDay = 15,
                dueDay = 22,
                active = true,
            )
        creditCardRepository.upsert(nubankCard)
        creditCardRepository.upsert(interCard)

        // 5. Two active installments ending in upcoming months
        val notebookInstallment =
            InstallmentPlan(
                id = INSTALLMENT_NOTEBOOK_ID,
                name = "Notebook Dell Inspiron",
                totalInstallments = 10,
                totalAmountCents = 450_000L,
                monthlyAmountCents = 45_000L,
                startYearMonth = cycleMonth.plusMonths(-7),
                endYearMonth = cycleMonth.plusMonths(2),
                categoryId = catOrFallback("cat_compras"),
                active = true,
                creditCardId = CARD_NUBANK_ID,
            )
        val sofaInstallment =
            InstallmentPlan(
                id = INSTALLMENT_SOFA_ID,
                name = "Sofá Retrátil Sala",
                totalInstallments = 6,
                totalAmountCents = 192_000L,
                monthlyAmountCents = 32_000L,
                startYearMonth = cycleMonth.plusMonths(-2),
                endYearMonth = cycleMonth.plusMonths(3),
                categoryId = catOrFallback("cat_moradia"),
                active = true,
                creditCardId = CARD_INTER_ID,
            )
        installmentRepository.upsert(notebookInstallment)
        installmentRepository.upsert(sofaInstallment)

        // 6. Two fixed bills (active monthly commitments)
        val rentBill =
            Subscription(
                id = FIXED_RENT_ID,
                name = "Aluguel Apartamento",
                amountCents = 210_000L,
                billingDay = 5,
                categoryId = catOrFallback("cat_moradia"),
                active = true,
                startYearMonth = cycleMonth.plusMonths(-6),
                billingMode = SubscriptionBillingMode.ACCOUNT,
            )
        val internetBill =
            Subscription(
                id = FIXED_INTERNET_ID,
                name = "Internet Fibra 500MB",
                amountCents = 11_990L,
                billingDay = 15,
                categoryId = catOrFallback("cat_assinaturas"),
                active = true,
                startYearMonth = cycleMonth.plusMonths(-6),
                billingMode = SubscriptionBillingMode.ACCOUNT,
            )
        subscriptionRepository.upsert(rentBill)
        subscriptionRepository.upsert(internetBill)

        // Schedule items for current cycle (1 paid fixed bill + 1 due fixed bill + 2 active installments)
        val rentDueDate = dateInsideCycle(cycleMonth, 5)
        val internetDueDate = dateInsideCycle(cycleMonth, 15)
        val instDueDate = dateInsideCycle(cycleMonth, 2)
        val sofaDueDate = dateInsideCycle(cycleMonth, 22)

        scheduleRepository.upsert(
            PaymentScheduleItem(
                id = "demo_sch_rent_${cycleMonth.year}_${cycleMonth.month}",
                kind = ScheduleKind.SUBSCRIPTION,
                refId = FIXED_RENT_ID,
                categoryId = rentBill.categoryId,
                dueDate = rentDueDate,
                amountCents = rentBill.amountCents,
                status = ScheduleStatus.PAID,
                paidAt = instant,
            ),
        )
        scheduleRepository.upsert(
            PaymentScheduleItem(
                id = "demo_sch_internet_${cycleMonth.year}_${cycleMonth.month}",
                kind = ScheduleKind.SUBSCRIPTION,
                refId = FIXED_INTERNET_ID,
                categoryId = internetBill.categoryId,
                dueDate = internetDueDate,
                amountCents = internetBill.amountCents,
                status = ScheduleStatus.DUE,
            ),
        )
        scheduleRepository.upsert(
            PaymentScheduleItem(
                id = "demo_sch_notebook_${cycleMonth.year}_${cycleMonth.month}",
                kind = ScheduleKind.INSTALLMENT,
                refId = INSTALLMENT_NOTEBOOK_ID,
                categoryId = notebookInstallment.categoryId,
                dueDate = instDueDate,
                amountCents = notebookInstallment.monthlyAmountCents,
                status = ScheduleStatus.PAID,
                paidAt = instant,
            ),
        )
        scheduleRepository.upsert(
            PaymentScheduleItem(
                id = "demo_sch_sofa_${cycleMonth.year}_${cycleMonth.month}",
                kind = ScheduleKind.INSTALLMENT,
                refId = INSTALLMENT_SOFA_ID,
                categoryId = sofaInstallment.categoryId,
                dueDate = sofaDueDate,
                amountCents = sofaInstallment.monthlyAmountCents,
                status = ScheduleStatus.DUE,
            ),
        )

        // 7. Next-cycle card bill preview (planned expense for Inter Black)
        val nextMonth = cycleMonth.plusMonths(1)
        val nextCardDueDate = dateInsideCycle(nextMonth, interCard.dueDay)
        val plannedInterBill =
            PlannedExpense(
                id = PLANNED_INTER_NEXT_BILL_ID,
                name = "Fatura Inter Black (Prévia)",
                amountCents = 84_500L,
                dueDate = nextCardDueDate,
                categoryId = catOrFallback("cat_compras"),
                note = "Prévia do próximo ciclo",
                active = true,
                createdAt = instant,
                creditCardId = CARD_INTER_ID,
            )
        plannedExpenseRepository?.upsert(plannedInterBill)
        scheduleRepository.upsert(
            PaymentScheduleItem(
                id = "demo_sch_planned_inter_${nextMonth.year}_${nextMonth.month}",
                kind = ScheduleKind.PLANNED,
                refId = PLANNED_INTER_NEXT_BILL_ID,
                categoryId = plannedInterBill.categoryId,
                dueDate = nextCardDueDate,
                amountCents = plannedInterBill.amountCents,
                status = ScheduleStatus.DUE,
            ),
        )

        // 8. One savings reserve & one linked goal
        val emergencyGoal =
            SavingsGoal(
                id = GOAL_EMERGENCY_ID,
                name = "Reserva de Emergência",
                category = GoalCategory.EMERGENCY_FUND,
                targetAmountCents = 3_000_000L,
                allocatedCents = 0L,
                // 10%
                monthlyAllocationPercentBps = 1000,
                targetMonth = cycleMonth.plusMonths(12),
                priority = 1,
                active = true,
                createdAt = instant,
            )
        val emergencyReserve =
            SavingsReserve(
                id = RESERVE_EMERGENCY_ID,
                name = "CDB Liquidez Diária 105% CDI",
                kind = ReserveKind.INVESTMENT,
                source = ReserveSource.MANUAL,
                balanceCents = 1_850_000L,
                institutionName = "Inter",
                linkedGoalId = GOAL_EMERGENCY_ID,
                note = "Reserva principal para imprevistos",
                updatedAt = instant,
                active = true,
            )
        savingsRepository.upsertGoal(emergencyGoal)
        savingsRepository.upsertReserve(emergencyReserve)

        // 9. Realistic incomes inside the cycle
        fun cycleDayOffset(days: Int): LocalDate {
            val candidate = cycleStart.plus(DatePeriod(days = days))
            return if (candidate > cycleEnd) cycleEnd else candidate
        }

        incomeRepository.upsert(
            IncomeEntry(
                id = "demo_inc_salary",
                receivedAt = cycleStart,
                amountCents = 850_000L,
                description = "Salário Mensal",
                kind = IncomeKind.INCOME,
                createdAt = instant,
                cycleYearMonth = cycleMonth,
            ),
        )
        incomeRepository.upsert(
            IncomeEntry(
                id = "demo_inc_freelance",
                receivedAt = cycleDayOffset(10),
                amountCents = 120_000L,
                description = "Projeto Freelance UI",
                kind = IncomeKind.INCOME,
                createdAt = instant,
                cycleYearMonth = cycleMonth,
            ),
        )

        // 10. Realistic expenses inside the cycle (including 1 paid Nubank card bill)
        val demoExpenses =
            listOf(
                Expense(
                    id = "demo_exp_bill_nubank_paid",
                    occurredAt = cycleDayOffset(2),
                    amountCents = 148_500L,
                    categoryId = catOrFallback("cat_compras"),
                    note = "Fatura Nubank Ultravioleta (Paga)",
                    merchant = "Nubank",
                    paymentMethod = PaymentMethod.CREDIT,
                    recurrenceType = RecurrenceType.ONE_TIME,
                    createdAt = instant,
                    creditCardId = CARD_NUBANK_ID,
                ),
                Expense(
                    id = "demo_exp_rent_paid",
                    occurredAt = cycleDayOffset(5),
                    amountCents = 210_000L,
                    categoryId = rentBill.categoryId,
                    note = "Aluguel Apartamento",
                    merchant = "Imobiliária Paulista",
                    paymentMethod = PaymentMethod.PIX,
                    recurrenceType = RecurrenceType.MONTHLY,
                    createdAt = instant,
                    scheduleItemId = "demo_sch_rent_${cycleMonth.year}_${cycleMonth.month}",
                ),
                Expense(
                    id = "demo_exp_grocery_1",
                    occurredAt = cycleDayOffset(3),
                    amountCents = 48_950L,
                    categoryId = catOrFallback("cat_mercado"),
                    note = "Compra do mês",
                    merchant = "Pão de Açúcar",
                    paymentMethod = PaymentMethod.DEBIT,
                    createdAt = instant,
                ),
                Expense(
                    id = "demo_exp_grocery_2",
                    occurredAt = cycleDayOffset(14),
                    amountCents = 31_240L,
                    categoryId = catOrFallback("cat_mercado"),
                    note = "Hortifruti e açougue",
                    merchant = "Hortifruti Oba",
                    paymentMethod = PaymentMethod.CREDIT,
                    createdAt = instant,
                    creditCardId = CARD_INTER_ID,
                ),
                Expense(
                    id = "demo_exp_dining_1",
                    occurredAt = cycleDayOffset(7),
                    amountCents = 12_800L,
                    categoryId = catOrFallback("cat_alimentacao"),
                    note = "Jantar sexta-feira",
                    merchant = "Cantina Bella Vista",
                    paymentMethod = PaymentMethod.CREDIT,
                    createdAt = instant,
                    creditCardId = CARD_NUBANK_ID,
                ),
                Expense(
                    id = "demo_exp_uber",
                    occurredAt = cycleDayOffset(8),
                    amountCents = 4_290L,
                    categoryId = catOrFallback("cat_transporte"),
                    note = "Uber escritório",
                    merchant = "Uber *Trip",
                    paymentMethod = PaymentMethod.CREDIT,
                    createdAt = instant,
                    creditCardId = CARD_NUBANK_ID,
                ),
                Expense(
                    id = "demo_exp_pharmacy",
                    occurredAt = cycleDayOffset(11),
                    amountCents = 8_750L,
                    categoryId = catOrFallback("cat_saude"),
                    note = "Farmácia",
                    merchant = "Drogasil",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = instant,
                ),
                Expense(
                    id = "demo_exp_coffee",
                    occurredAt = cycleDayOffset(12),
                    amountCents = 3_400L,
                    categoryId = catOrFallback("cat_alimentacao"),
                    note = "Café da manhã",
                    merchant = "Padaria Real",
                    paymentMethod = PaymentMethod.DEBIT,
                    createdAt = instant,
                ),
            )
        demoExpenses.forEach { expenseRepository.upsert(it) }

        return cycleMonth
    }

    /**
     * Wipes demo sandbox data cleanly with zero residue when the user exits demo mode
     * ("Sair do modo demonstração").
     *
     * Refuses to wipe if [KEY_DEMO_MODE] is not `"true"` so real user data is never affected.
     */
    suspend fun clearDemoData(): Boolean {
        if (!isDemoMode()) return false

        if (localDataMaintenanceRepository != null) {
            localDataMaintenanceRepository.resetLocalData()
            return true
        }

        // Fallback cleanup when no LocalDataMaintenanceRepository is wired
        expenseRepository.listAll().filter { it.id.startsWith(DEMO_ID_PREFIX) }.forEach {
            expenseRepository.delete(it.id)
        }
        incomeRepository.listAll().filter { it.id.startsWith(DEMO_ID_PREFIX) }.forEach {
            incomeRepository.delete(it.id)
        }
        plannedExpenseRepository?.list()?.filter { it.id.startsWith(DEMO_ID_PREFIX) }?.forEach {
            plannedExpenseRepository.delete(it.id)
        }
        savingsRepository.listReserves().filter { it.id.startsWith(DEMO_ID_PREFIX) }.forEach {
            savingsRepository.deleteReserve(it.id)
        }
        savingsRepository.listGoals().filter { it.id.startsWith(DEMO_ID_PREFIX) }.forEach {
            savingsRepository.deleteGoal(it.id)
        }
        creditCardRepository.list().filter { it.id.startsWith(DEMO_ID_PREFIX) }.forEach {
            creditCardRepository.deactivate(it.id)
        }
        installmentRepository.list().filter { it.id.startsWith(DEMO_ID_PREFIX) }.forEach {
            installmentRepository.deactivate(it.id)
        }
        subscriptionRepository.list().filter { it.id.startsWith(DEMO_ID_PREFIX) }.forEach {
            subscriptionRepository.deactivate(it.id)
        }
        settingsRepository.setString(KEY_DEMO_MODE, "false")
        settingsRepository.setString(FinanceSettingKeys.CYCLE_MODE, BudgetCycleMode.CALENDAR_MONTH.id)
        return true
    }

    private fun dateInsideCycle(
        yearMonth: YearMonth,
        day: Int,
    ): LocalDate {
        val lastDay = com.samluiz.gyst.domain.model.BrazilianHolidays.daysInMonth(yearMonth.year, yearMonth.month)
        return LocalDate(yearMonth.year, yearMonth.month, day.coerceIn(1, lastDay))
    }

    companion object {
        const val KEY_DEMO_MODE = "app.demo_mode"
        const val DEMO_ID_PREFIX = "demo_"

        const val CARD_NUBANK_ID = "demo_card_nubank"
        const val CARD_INTER_ID = "demo_card_inter"
        const val INSTALLMENT_NOTEBOOK_ID = "demo_inst_notebook"
        const val INSTALLMENT_SOFA_ID = "demo_inst_sofa"
        const val FIXED_RENT_ID = "demo_sub_aluguel"
        const val FIXED_INTERNET_ID = "demo_sub_internet"
        const val PLANNED_INTER_NEXT_BILL_ID = "demo_planned_bill_inter_next"
        const val RESERVE_EMERGENCY_ID = "demo_res_emergency"
        const val GOAL_EMERGENCY_ID = "demo_goal_emergency"
    }
}
