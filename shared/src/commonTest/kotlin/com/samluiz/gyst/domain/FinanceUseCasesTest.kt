package com.samluiz.gyst.domain

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.repository.*
import com.samluiz.gyst.domain.usecase.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

class FinanceUseCasesTest {
    @Test
    fun createBudgetMonthRejectsNegative() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val useCase = CreateBudgetMonthUseCase(budgetRepo)

            assertFailsWith<FinanceError.NegativeAmount> {
                useCase(YearMonth(2026, 2), -1)
            }
        }

    @Test
    fun monthlySummaryComputesRemainingAndCommitments() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()

            val month = budgetRepo.createOrUpdateMonth(YearMonth(2026, 2), 5_000_00)
            budgetRepo.setAllocations(
                month.id,
                listOf(
                    BudgetAllocation("a1", month.id, "cat1", 2_000_00),
                    BudgetAllocation("a2", month.id, "cat2", 1_000_00),
                ),
            )
            expenseRepo.upsert(
                Expense(
                    id = "e1",
                    occurredAt = LocalDate(2026, 2, 5),
                    amountCents = 500_00,
                    categoryId = "cat1",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-02-05T00:00:00Z"),
                ),
            )
            scheduleRepo.commitments[YearMonth(2026, 2).toString()] = 1_700_00

            val result =
                ComputeMonthlySummaryUseCase(
                    budgetRepo,
                    expenseRepo,
                    scheduleRepo,
                )(YearMonth(2026, 2))

            assertEquals(5_000_00, result.totalIncomeCents)
            assertEquals(3_000_00, result.plannedTotalCents)
            assertEquals(500_00, result.spentTotalCents)
            assertEquals(2_800_00, result.remainingTotalCents)
            assertEquals(1_700_00, result.commitmentsCents)
        }

    @Test
    fun monthlySummaryCategoryIncludesExpensesSubscriptionsAndInstallments() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()
            val subscriptionRepo = FakeSubscriptionRepository()
            val installmentRepo = FakeInstallmentRepository()

            val month = YearMonth(2026, 3)
            val created = budgetRepo.createOrUpdateMonth(month, 2_500_00)
            budgetRepo.setAllocations(
                created.id,
                listOf(BudgetAllocation("a1", created.id, "cat-home", 2_000_00)),
            )

            expenseRepo.upsert(
                Expense(
                    id = "e1",
                    occurredAt = LocalDate(2026, 3, 6),
                    amountCents = 300_00,
                    categoryId = "cat-home",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-03-06T00:00:00Z"),
                ),
            )
            subscriptionRepo.upsert(
                Subscription(
                    id = "s1",
                    name = "Internet",
                    amountCents = 120_00,
                    billingDay = 10,
                    categoryId = "cat-home",
                    active = true,
                    startYearMonth = month,
                ),
            )
            installmentRepo.upsert(
                InstallmentPlan(
                    id = "i1",
                    name = "Notebook",
                    totalInstallments = 10,
                    totalAmountCents = 2_000_00,
                    monthlyAmountCents = 200_00,
                    startYearMonth = YearMonth(2026, 2),
                    endYearMonth = YearMonth(2026, 11),
                    categoryId = "cat-home",
                    active = true,
                ),
            )
            scheduleRepo.upsert(
                PaymentScheduleItem(
                    id = "ps-sub-1",
                    kind = ScheduleKind.SUBSCRIPTION,
                    refId = "s1",
                    categoryId = "cat-home",
                    dueDate = LocalDate(2026, 3, 10),
                    amountCents = 120_00,
                    status = ScheduleStatus.DUE,
                ),
            )
            scheduleRepo.upsert(
                PaymentScheduleItem(
                    id = "ps-ins-1",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = "i1",
                    categoryId = "cat-home",
                    dueDate = LocalDate(2026, 3, 1),
                    amountCents = 200_00,
                    status = ScheduleStatus.DUE,
                ),
            )
            scheduleRepo.commitments[month.toString()] = 320_00

            val result =
                ComputeMonthlySummaryUseCase(
                    budgetRepo,
                    expenseRepo,
                    scheduleRepo,
                )(month)

            val home = result.perCategory.first { it.categoryId == "cat-home" }
            assertEquals(620_00, home.spentCents)
        }

    @Test
    fun billingDayClampsToMonthEnd() {
        val due = dueDateForMonth(YearMonth(2026, 2), 31)
        assertEquals(LocalDate(2026, 2, 28), due)
    }

    @Test
    fun installmentSchedulePreservesEveryCent() =
        runTest {
            val installmentRepo = FakeInstallmentRepository()
            val scheduleRepo = FakeScheduleRepository()
            val plan =
                InstallmentPlan(
                    id = "i-exact",
                    name = "Exact split",
                    totalInstallments = 3,
                    totalAmountCents = 100,
                    monthlyAmountCents = 34,
                    startYearMonth = YearMonth(2026, 7),
                    endYearMonth = YearMonth(2026, 9),
                    categoryId = "cat",
                    active = true,
                )

            CreateInstallmentPlanUseCase(installmentRepo, scheduleRepo)(plan)

            assertEquals(listOf(34L, 33L, 33L), scheduleRepo.items.sortedBy { it.dueDate }.map { it.amountCents })
            assertEquals(100L, scheduleRepo.items.sumOf { it.amountCents })
        }

    @Test
    fun forecastShowsFreedCashAfterCommitmentEnds() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val scheduleRepo = FakeScheduleRepository()

            val monthA = budgetRepo.createOrUpdateMonth(YearMonth(2026, 7), 4_000_00)
            budgetRepo.setAllocations(monthA.id, listOf(BudgetAllocation("a1", monthA.id, "cat1", 2_000_00)))
            scheduleRepo.commitments[YearMonth(2026, 7).toString()] = 1_700_00

            val monthB = budgetRepo.createOrUpdateMonth(YearMonth(2026, 8), 4_000_00)
            budgetRepo.setAllocations(monthB.id, listOf(BudgetAllocation("a2", monthB.id, "cat1", 2_000_00)))
            scheduleRepo.commitments[YearMonth(2026, 8).toString()] = 0

            val out =
                ComputeCashFlowForecastUseCase(budgetRepo, scheduleRepo, FakeRecurringExpenseRepository())(
                    LocalDate(2026, 7, 1),
                    2,
                )

            assertEquals(2_300_00, out[0].expectedFreeBalanceCents)
            assertEquals(4_000_00, out[1].expectedFreeBalanceCents)
        }

    @Test
    fun forecastCarriesRecurringBaselineIntoFutureMonths() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val scheduleRepo = FakeScheduleRepository()
            val recurringRepo = FakeRecurringExpenseRepository()

            budgetRepo.createOrUpdateMonth(YearMonth(2026, 7), 4_000_00)
            recurringRepo.upsert(
                RecurringExpenseSeries(
                    id = "er1",
                    startYearMonth = YearMonth(2026, 7),
                    endYearMonth = null,
                    dayOfMonth = 10,
                    amountCents = 700_00,
                    categoryId = "cat1",
                    note = null,
                    merchant = null,
                    paymentMethod = PaymentMethod.DEBIT,
                    active = true,
                ),
            )

            val out = ComputeCashFlowForecastUseCase(budgetRepo, scheduleRepo, recurringRepo)(LocalDate(2026, 7, 1), 3)

            assertEquals(700_00, out[0].recurringCents)
            assertEquals(700_00, out[1].recurringCents)
            assertEquals(700_00, out[2].recurringCents)
        }

    @Test
    fun forecastUsesMonthSpecificRecurringWhenPresent() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val scheduleRepo = FakeScheduleRepository()
            val recurringRepo = FakeRecurringExpenseRepository()

            budgetRepo.createOrUpdateMonth(YearMonth(2026, 7), 4_000_00)
            recurringRepo.upsert(
                RecurringExpenseSeries(
                    id = "er-base",
                    startYearMonth = YearMonth(2026, 7),
                    endYearMonth = YearMonth(2026, 7),
                    dayOfMonth = 10,
                    amountCents = 700_00,
                    categoryId = "cat1",
                    note = null,
                    merchant = null,
                    paymentMethod = PaymentMethod.DEBIT,
                    active = true,
                ),
            )
            recurringRepo.upsert(
                RecurringExpenseSeries(
                    id = "er-aug",
                    startYearMonth = YearMonth(2026, 8),
                    endYearMonth = null,
                    dayOfMonth = 10,
                    amountCents = 900_00,
                    categoryId = "cat1",
                    note = null,
                    merchant = null,
                    paymentMethod = PaymentMethod.DEBIT,
                    active = true,
                ),
            )

            val out = ComputeCashFlowForecastUseCase(budgetRepo, scheduleRepo, recurringRepo)(LocalDate(2026, 7, 1), 2)

            assertEquals(700_00, out[0].recurringCents)
            assertEquals(900_00, out[1].recurringCents)
        }

    @Test
    fun rolloverCopiesMonthlyRecurringExpenseToTargetMonth() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val useCase = HandleMonthRolloverUseCase(budgetRepo, expenseRepo, recurringRepo)

            recurringRepo.upsert(
                RecurringExpenseSeries(
                    id = "prev-rec",
                    startYearMonth = YearMonth(2026, 7),
                    endYearMonth = null,
                    dayOfMonth = 31,
                    amountCents = 550_00,
                    categoryId = "cat-rent",
                    note = "Rent",
                    merchant = null,
                    paymentMethod = PaymentMethod.TRANSFER,
                    active = true,
                ),
            )

            useCase(YearMonth(2026, 8))

            val august = expenseRepo.byMonth(YearMonth(2026, 8))
            assertEquals(1, august.size)
            assertEquals(550_00, august.first().amountCents)
            assertEquals(LocalDate(2026, 8, 31), august.first().occurredAt)
            assertEquals(RecurrenceType.MONTHLY, august.first().recurrenceType)
        }

    @Test
    fun rolloverDoesNotCopyOneTimeExpenses() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val useCase = HandleMonthRolloverUseCase(budgetRepo, expenseRepo, recurringRepo)

            expenseRepo.upsert(
                Expense(
                    id = "prev-one-time",
                    occurredAt = LocalDate(2026, 7, 15),
                    amountCents = 999_00,
                    categoryId = "cat-variable",
                    note = "New shoes",
                    paymentMethod = PaymentMethod.DEBIT,
                    recurrenceType = RecurrenceType.ONE_TIME,
                    createdAt = Instant.parse("2026-07-15T00:00:00Z"),
                ),
            )

            useCase(YearMonth(2026, 8))

            assertEquals(0, expenseRepo.byMonth(YearMonth(2026, 8)).size)
        }

    @Test
    fun rolloverIsIdempotentForAlreadyCopiedRecurringExpenses() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val useCase = HandleMonthRolloverUseCase(budgetRepo, expenseRepo, recurringRepo)

            recurringRepo.upsert(
                RecurringExpenseSeries(
                    id = "prev-rec-1",
                    startYearMonth = YearMonth(2026, 7),
                    endYearMonth = null,
                    dayOfMonth = 10,
                    amountCents = 400_00,
                    categoryId = "cat-sub",
                    note = "Cloud",
                    merchant = null,
                    paymentMethod = PaymentMethod.DEBIT,
                    active = true,
                ),
            )

            useCase(YearMonth(2026, 8))
            useCase(YearMonth(2026, 8))

            val august = expenseRepo.byMonth(YearMonth(2026, 8))
            assertEquals(1, august.size)
            assertEquals(400_00, august.first().amountCents)
        }

    @Test
    fun creditCardInvoiceMonthAdvancesOnOrAfterClosingDay() {
        assertEquals(YearMonth(2026, 7), creditCardInvoiceMonth(LocalDate(2026, 7, 24), closingDay = 25))
        assertEquals(YearMonth(2026, 8), creditCardInvoiceMonth(LocalDate(2026, 7, 25), closingDay = 25))
        assertEquals(YearMonth(2026, 8), creditCardInvoiceMonth(LocalDate(2026, 7, 26), closingDay = 25))
        assertEquals(YearMonth(2027, 1), creditCardInvoiceMonth(LocalDate(2026, 12, 28), closingDay = 25))
        assertEquals(YearMonth(2026, 3), creditCardInvoiceMonth(LocalDate(2026, 2, 28), closingDay = 31))
    }

    @Test
    fun monthlySummaryPrefersLoggedInflowsAndFallsBackToPlannedBudget() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()
            val incomeRepo = FakeIncomeRepository()

            val month = YearMonth(2026, 7)
            budgetRepo.createOrUpdateMonth(month, 5_000_00)
            val useCase = ComputeMonthlySummaryUseCase(budgetRepo, expenseRepo, scheduleRepo, incomeRepo)

            val fallbackSummary = useCase(month)
            assertEquals(5_000_00, fallbackSummary.totalIncomeCents)
            assertEquals(5_000_00, fallbackSummary.plannedIncomeCents)
            assertEquals(0L, fallbackSummary.loggedIncomeCents)

            incomeRepo.upsert(
                IncomeEntry(
                    id = "inc-1",
                    receivedAt = LocalDate(2026, 7, 5),
                    amountCents = 6_200_00,
                    description = "Salario",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-07-05T09:00:00Z"),
                ),
            )
            incomeRepo.upsert(
                IncomeEntry(
                    id = "inc-2",
                    receivedAt = LocalDate(2026, 7, 12),
                    amountCents = 300_00,
                    description = "Reembolso",
                    kind = IncomeKind.REFUND,
                    createdAt = Instant.parse("2026-07-12T10:00:00Z"),
                ),
            )

            val loggedSummary = useCase(month)
            assertEquals(6_500_00, loggedSummary.totalIncomeCents)
            assertEquals(6_500_00, loggedSummary.loggedIncomeCents)
            assertEquals(5_000_00, loggedSummary.plannedIncomeCents)
            assertEquals(6_500_00, loggedSummary.remainingTotalCents)
        }

    @Test
    fun forecastIncludesCurrentMonthActualExpensesAndLoggedIncome() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val scheduleRepo = FakeScheduleRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val expenseRepo = FakeExpenseRepository()
            val incomeRepo = FakeIncomeRepository()

            budgetRepo.createOrUpdateMonth(YearMonth(2026, 7), 4_000_00)
            incomeRepo.upsert(
                IncomeEntry(
                    id = "inc-1",
                    receivedAt = LocalDate(2026, 7, 5),
                    amountCents = 5_000_00,
                    description = "Salario",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-07-05T08:00:00Z"),
                ),
            )
            expenseRepo.upsert(
                Expense(
                    id = "exp-1",
                    occurredAt = LocalDate(2026, 7, 10),
                    amountCents = 1_500_00,
                    categoryId = "cat1",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-07-10T10:00:00Z"),
                ),
            )
            scheduleRepo.commitments[YearMonth(2026, 7).toString()] = 500_00
            scheduleRepo.commitments[YearMonth(2026, 8).toString()] = 500_00

            val forecast =
                ComputeCashFlowForecastUseCase(
                    budgetRepo,
                    scheduleRepo,
                    recurringRepo,
                    expenseRepo,
                    incomeRepo,
                )(LocalDate(2026, 7, 1), 2)

            assertEquals(5_000_00, forecast[0].incomeCents)
            assertEquals(2_000_00, forecast[0].expectedSpendCents)
            assertEquals(3_000_00, forecast[0].expectedFreeBalanceCents)
            assertEquals(5_000_00, forecast[1].incomeCents)
            assertEquals(4_500_00, forecast[1].expectedFreeBalanceCents)
        }

    @Test
    fun monthlySummaryAppliesGoalAllocationOnlyToCurrentAndFutureCycles() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()
            val incomeRepo = FakeIncomeRepository()

            val pastMonth = YearMonth(2025, 1)
            val futureMonth = YearMonth(2099, 1)
            budgetRepo.createOrUpdateMonth(pastMonth, 1_000_000L)
            budgetRepo.createOrUpdateMonth(futureMonth, 1_000_000L)

            val useCase = ComputeMonthlySummaryUseCase(budgetRepo, expenseRepo, scheduleRepo, incomeRepo)
            val pastSummary = useCase(pastMonth, goalAllocationPercentBps = 5_000)
            val futureSummary = useCase(futureMonth, goalAllocationPercentBps = 5_000)

            assertEquals(0L, pastSummary.goalAllocationCents)
            assertEquals(1_000_000L, pastSummary.remainingTotalCents)

            assertEquals(500_000L, futureSummary.goalAllocationCents)
            assertEquals(500_000L, futureSummary.remainingTotalCents)
        }

    @Test
    fun forecastWithPenultimateBusinessDayCycleCountsMonthlyCommitmentsOncePerCycle() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val scheduleRepo = FakeScheduleRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val subRepo = FakeSubscriptionRepository()

            val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
            budgetRepo.createOrUpdateMonth(YearMonth(2027, 1), 1_250_000L)
            // Subscriptions billed on days 27 & 28 used to fall 0x in Feb and 2x in Mar under date-range queries
            UpsertSubscriptionUseCase(subRepo, scheduleRepo)(
                subscription = Subscription("sub-rent", "Aluguel", 55_195L, 27, "cat-home", true, YearMonth(2027, 1)),
                monthsAhead = 6,
                scheduleStartYearMonth = YearMonth(2027, 1),
            )
            UpsertSubscriptionUseCase(subRepo, scheduleRepo)(
                subscription = Subscription("sub-power", "Energia", 17_140L, 28, "cat-home", true, YearMonth(2027, 1)),
                monthsAhead = 6,
                scheduleStartYearMonth = YearMonth(2027, 1),
            )

            val (janCycleStart, _) = FinancialCycle.bounds(YearMonth(2027, 1), cycleConfig)
            val forecast =
                ComputeCashFlowForecastUseCase(budgetRepo, scheduleRepo, recurringRepo)(
                    fromDate = janCycleStart,
                    monthsAhead = 6,
                    cycleConfig = cycleConfig,
                )

            assertEquals(6, forecast.size)
            forecast.forEach { month ->
                assertEquals(
                    72_335L,
                    month.commitmentsCents,
                    "Expected smooth 1x commitment total in ${month.yearMonth} with no 0x/2x sawtooth jump",
                )
            }
        }

    @Test
    fun forecastAndSummaryExcludeRefundsFromFutureRecurringIncomeAndGoalAllocation() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val incomeRepo = FakeIncomeRepository()

            // Current cycle (Dec 2026): R$ 10.000,00 salary + R$ 500,00 card refund
            incomeRepo.upsert(
                IncomeEntry(
                    id = "inc-salary",
                    receivedAt = LocalDate(2026, 12, 1),
                    amountCents = 1_000_000L,
                    description = "Salário",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-12-01T10:00:00Z"),
                ),
            )
            incomeRepo.upsert(
                IncomeEntry(
                    id = "inc-refund",
                    receivedAt = LocalDate(2026, 12, 3),
                    amountCents = 50_000L,
                    description = "Estorno de pagamento",
                    kind = IncomeKind.REFUND,
                    createdAt = Instant.parse("2026-12-03T10:00:00Z"),
                ),
            )
            // Future month (Jan 2027): only a R$ 100,00 refund, zero real salary logged yet
            incomeRepo.upsert(
                IncomeEntry(
                    id = "inc-future-refund",
                    receivedAt = LocalDate(2027, 1, 3),
                    amountCents = 10_000L,
                    description = "Estorno loja",
                    kind = IncomeKind.REFUND,
                    createdAt = Instant.parse("2027-01-03T10:00:00Z"),
                ),
            )

            val forecast =
                ComputeCashFlowForecastUseCase(
                    budgetRepository = budgetRepo,
                    scheduleRepository = scheduleRepo,
                    recurringExpenseRepository = recurringRepo,
                    expenseRepository = expenseRepo,
                    incomeRepository = incomeRepo,
                )(
                    fromDate = LocalDate(2026, 12, 1),
                    monthsAhead = 3,
                    // 10%
                    goalAllocationPercentBps = 1_000,
                )

            // Current month (offset 0) preserves cash-accurate total inflows (10.500),
            // but goal allocation (10% of 10.000 = 1.000) and all future months (10.000) NEVER count refunds!
            assertEquals(1_050_000L, forecast[0].incomeCents)
            assertEquals(100_000L, forecast[0].goalAllocationCents)
            assertEquals(1_000_000L, forecast[1].incomeCents)
            assertEquals(100_000L, forecast[1].goalAllocationCents)
            assertEquals(1_000_000L, forecast[2].incomeCents)

            // Future month summary never flags a refund as received salary (`loggedIncomeCents == 0L`)
            val janSummary =
                ComputeMonthlySummaryUseCase(budgetRepo, expenseRepo, scheduleRepo, incomeRepo)(
                    yearMonth = YearMonth(2027, 1),
                    goalAllocationPercentBps = 1_000,
                    fallbackIncomeCents = 1_000_000L,
                )
            assertEquals(0L, janSummary.loggedIncomeCents)
            assertEquals(1_000_000L, janSummary.totalIncomeCents)
            assertEquals(100_000L, janSummary.goalAllocationCents)
        }

    @Test
    fun forecastIncludesAlreadyPostedFutureBillExpensesMatchingMonthlySummary() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val incomeRepo = FakeIncomeRepository()

            budgetRepo.createOrUpdateMonth(YearMonth(2026, 12), 1_250_000L)
            budgetRepo.createOrUpdateMonth(YearMonth(2027, 1), 1_250_000L)
            budgetRepo.createOrUpdateMonth(YearMonth(2027, 2), 1_250_000L)

            // Current month (Dec 2026): logged expenses + 1 due commitment
            expenseRepo.upsert(
                Expense(
                    id = "exp-dec",
                    occurredAt = LocalDate(2026, 12, 3),
                    amountCents = 500_000L,
                    categoryId = "cat-1",
                    note = "Fatura Dez",
                    merchant = "Cartão",
                    paymentMethod = PaymentMethod.CREDIT,
                    recurrenceType = RecurrenceType.ONE_TIME,
                    createdAt = Instant.parse("2026-12-01T10:00:00Z"),
                ),
            )
            // Next month (Jan 2027): already-posted open card bill expenses (R$ 2.194,71) + remaining due commitments (R$ 1.316,37)
            expenseRepo.upsert(
                Expense(
                    id = "exp-jan-bill",
                    occurredAt = LocalDate(2027, 1, 3),
                    amountCents = 219_471L,
                    categoryId = "cat-1",
                    note = "Parcelas fatura Jan",
                    merchant = "Cartão",
                    paymentMethod = PaymentMethod.CREDIT,
                    recurrenceType = RecurrenceType.ONE_TIME,
                    createdAt = Instant.parse("2026-12-01T10:00:00Z"),
                ),
            )
            scheduleRepo.upsert(
                PaymentScheduleItem(
                    id = "sched-jan-due",
                    kind = ScheduleKind.SUBSCRIPTION,
                    refId = "sub-1",
                    dueDate = LocalDate(2027, 1, 10),
                    amountCents = 131_637L,
                    categoryId = "cat-1",
                    status = ScheduleStatus.DUE,
                    paidAt = null,
                ),
            )
            scheduleRepo.upsert(
                PaymentScheduleItem(
                    id = "sched-feb-due",
                    kind = ScheduleKind.SUBSCRIPTION,
                    refId = "sub-1",
                    dueDate = LocalDate(2027, 2, 10),
                    amountCents = 193_849L,
                    categoryId = "cat-1",
                    status = ScheduleStatus.DUE,
                    paidAt = null,
                ),
            )

            val forecast =
                ComputeCashFlowForecastUseCase(
                    budgetRepository = budgetRepo,
                    scheduleRepository = scheduleRepo,
                    recurringExpenseRepository = recurringRepo,
                    expenseRepository = expenseRepo,
                    incomeRepository = incomeRepo,
                )(
                    fromDate = LocalDate(2026, 12, 2),
                    monthsAhead = 3,
                    variableBaselineCents = 300_000L,
                )
            val janSummary =
                ComputeMonthlySummaryUseCase(budgetRepo, expenseRepo, scheduleRepo, incomeRepo)(
                    yearMonth = YearMonth(2027, 1),
                )

            // Jan 2027 fixed forecast MUST include already-posted bill expenses (219_471 + 131_637 = 351_108),
            // matching MonthlySummary.remainingTotalCents to the exact cent.
            assertEquals(351_108L, forecast[1].expectedSpendCents)
            assertEquals(898_892L, forecast[1].expectedFreeBalanceCents)
            assertEquals(janSummary.remainingTotalCents, forecast[1].expectedFreeBalanceCents)
            // Realistic forecast never drops below fixedSpend and preserves variable baseline cleanly
            assertEquals(431_637L, forecast[1].realisticSpendCents)
            // Feb 2027 (zero posted expenses) keeps pure commitments + variable baseline
            assertEquals(193_849L, forecast[2].expectedSpendCents)
            assertEquals(493_849L, forecast[2].realisticSpendCents)
        }

    @Test
    fun upsertSubscriptionWithEndYearMonthStopsSchedulesAfterEndAndDeletesStrayFutureSchedules() =
        runTest {
            val subRepo = FakeSubscriptionRepository()
            val scheduleRepo = FakeScheduleRepository()
            val useCase = UpsertSubscriptionUseCase(subRepo, scheduleRepo)

            // Initially indefinite subscription generates 6 months (Dec 2026 .. May 2027)
            val baseSub =
                Subscription(
                    id = "sub-parents-rent",
                    name = "Aluguel Pais",
                    amountCents = 55_195L,
                    billingDay = 27,
                    categoryId = "cat-home",
                    active = true,
                    startYearMonth = YearMonth(2026, 12),
                    endYearMonth = null,
                    matchKeyword = "Renascer",
                )
            useCase(baseSub, monthsAhead = 6, scheduleStartYearMonth = YearMonth(2026, 12))
            assertEquals(55_195L, scheduleRepo.commitmentsForMonth(YearMonth(2027, 4)))

            // User sets endYearMonth = Feb 2027 -> Mar/Apr/May schedules MUST be deleted!
            useCase(
                subscription = baseSub.copy(endYearMonth = YearMonth(2027, 2)),
                monthsAhead = 6,
                scheduleStartYearMonth = YearMonth(2026, 12),
            )
            assertEquals(55_195L, scheduleRepo.commitmentsForMonth(YearMonth(2026, 12)))
            assertEquals(55_195L, scheduleRepo.commitmentsForMonth(YearMonth(2027, 1)))
            assertEquals(55_195L, scheduleRepo.commitmentsForMonth(YearMonth(2027, 2)))
            assertEquals(0L, scheduleRepo.commitmentsForMonth(YearMonth(2027, 3)))
            assertEquals(0L, scheduleRepo.commitmentsForMonth(YearMonth(2027, 4)))
        }

    @Test
    fun monthlySummaryDifferentiatesPlannedVsActualIncomeAcrossClosedActiveAndFutureCycles() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()
            val storedIncomes =
                mutableListOf(
                    // Closed month (Nov 2026): received R$ 9.500 (planned was R$ 10.000) + R$ 150 refund
                    IncomeEntry(
                        id = "inc-nov-1",
                        receivedAt = LocalDate(2026, 11, 5),
                        amountCents = 950_000L,
                        description = "Salário Nov",
                        kind = IncomeKind.INCOME,
                        createdAt = Instant.parse("2026-11-05T10:00:00Z"),
                    ),
                    IncomeEntry(
                        id = "inc-nov-ref",
                        receivedAt = LocalDate(2026, 11, 12),
                        amountCents = 15_000L,
                        description = "Estorno loja",
                        kind = IncomeKind.REFUND,
                        createdAt = Instant.parse("2026-11-12T10:00:00Z"),
                    ),
                    // Active month (Dec 2026): only R$ 6.000 received so far, planned R$ 10.000
                    IncomeEntry(
                        id = "inc-dec-1",
                        receivedAt = LocalDate(2026, 12, 2),
                        amountCents = 600_000L,
                        description = "Adiantamento Dez",
                        kind = IncomeKind.INCOME,
                        createdAt = Instant.parse("2026-12-02T10:00:00Z"),
                    ),
                )
            val incomeRepo =
                object : IncomeRepository {
                    override suspend fun upsert(entry: IncomeEntry) = Unit

                    override suspend fun delete(id: String) = Unit

                    override suspend fun getById(id: String): IncomeEntry? = storedIncomes.firstOrNull { it.id == id }

                    override suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry> =
                        storedIncomes.filter { YearMonth.fromDate(it.receivedAt) == yearMonth }

                    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf { it.amountCents }

                    override suspend fun recurringMonthlyTotal(yearMonth: YearMonth): Long =
                        byMonth(yearMonth).filter { it.kind != IncomeKind.REFUND }.sumOf { it.amountCents }
                }

            budgetRepo.createOrUpdateMonth(YearMonth(2026, 11), 1_000_000L)
            budgetRepo.createOrUpdateMonth(YearMonth(2026, 12), 1_000_000L)
            budgetRepo.createOrUpdateMonth(YearMonth(2027, 1), 1_050_000L)

            val summaryUseCase =
                ComputeMonthlySummaryUseCase(
                    budgetRepository = budgetRepo,
                    expenseRepository = expenseRepo,
                    scheduleRepository = scheduleRepo,
                    incomeRepository = incomeRepo,
                    now = { Instant.parse("2026-12-05T12:00:00Z") },
                )

            val closedNov = summaryUseCase(YearMonth(2026, 11))
            assertEquals(CycleLifecycle.CLOSED, closedNov.cycleLifecycle)
            assertEquals(1_000_000L, closedNov.explicitPlannedIncomeCents)
            assertEquals(950_000L, closedNov.receivedIncomeExcludingRefundsCents)
            assertEquals(965_000L, closedNov.totalIncomeCents)

            val activeDec = summaryUseCase(YearMonth(2026, 12))
            assertEquals(CycleLifecycle.ACTIVE, activeDec.cycleLifecycle)
            assertEquals(1_000_000L, activeDec.explicitPlannedIncomeCents)
            assertEquals(600_000L, activeDec.receivedIncomeExcludingRefundsCents)
            // Active cycle continues using planned income for remaining balance when planned > received
            assertEquals(1_000_000L, activeDec.totalIncomeCents)

            val futureJan = summaryUseCase(YearMonth(2027, 1))
            assertEquals(CycleLifecycle.FUTURE, futureJan.cycleLifecycle)
            assertEquals(1_050_000L, futureJan.explicitPlannedIncomeCents)
            assertEquals(0L, futureJan.receivedIncomeExcludingRefundsCents)
            assertEquals(1_050_000L, futureJan.totalIncomeCents)
        }

    @Test
    fun includeRefundsAsIncomeToggleControlsCurrentAndClosedCyclesWithoutInflatingFuture() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val storedIncomes =
                listOf(
                    IncomeEntry(
                        id = "inc-nov-sal",
                        receivedAt = LocalDate(2026, 11, 5),
                        amountCents = 1_400_683L,
                        description = "Salário Nov",
                        kind = IncomeKind.INCOME,
                        createdAt = Instant.parse("2026-11-05T10:00:00Z"),
                    ),
                    IncomeEntry(
                        id = "inc-nov-ref",
                        receivedAt = LocalDate(2026, 11, 13),
                        amountCents = 3_555L,
                        description = "Estorno Nov",
                        kind = IncomeKind.REFUND,
                        createdAt = Instant.parse("2026-11-13T10:00:00Z"),
                    ),
                    IncomeEntry(
                        id = "inc-dec-sal",
                        receivedAt = LocalDate(2026, 12, 1),
                        amountCents = 1_369_186L,
                        description = "Salário Dez",
                        kind = IncomeKind.INCOME,
                        createdAt = Instant.parse("2026-12-01T10:00:00Z"),
                    ),
                    IncomeEntry(
                        id = "inc-dec-ref",
                        receivedAt = LocalDate(2026, 12, 3),
                        amountCents = 16_445L,
                        description = "Estornos Dez",
                        kind = IncomeKind.REFUND,
                        createdAt = Instant.parse("2026-12-03T10:00:00Z"),
                    ),
                )
            val incomeRepo =
                object : IncomeRepository {
                    override suspend fun upsert(entry: IncomeEntry) = Unit

                    override suspend fun delete(id: String) = Unit

                    override suspend fun getById(id: String): IncomeEntry? = storedIncomes.firstOrNull { it.id == id }

                    override suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry> =
                        storedIncomes.filter { YearMonth.fromDate(it.receivedAt) == yearMonth }

                    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf { it.amountCents }

                    override suspend fun recurringMonthlyTotal(yearMonth: YearMonth): Long =
                        byMonth(yearMonth).filter { it.kind != IncomeKind.REFUND }.sumOf { it.amountCents }
                }
            budgetRepo.createOrUpdateMonth(YearMonth(2026, 12), 1_250_000L)
            budgetRepo.createOrUpdateMonth(YearMonth(2027, 1), 1_250_000L)
            recurringRepo.upsert(
                RecurringExpenseSeries(
                    id = "rec-legacy",
                    categoryId = "cat_1",
                    amountCents = 15_087L,
                    dayOfMonth = 10,
                    note = "Legacy recurring",
                    merchant = null,
                    paymentMethod = PaymentMethod.DEBIT,
                    startYearMonth = YearMonth(2026, 12),
                    endYearMonth = null,
                    active = true,
                ),
            )

            val summaryUseCase =
                ComputeMonthlySummaryUseCase(
                    budgetRepository = budgetRepo,
                    expenseRepository = expenseRepo,
                    scheduleRepository = scheduleRepo,
                    incomeRepository = incomeRepo,
                    now = { Instant.parse("2026-12-05T12:00:00Z") },
                )
            val forecastUseCase =
                ComputeCashFlowForecastUseCase(
                    budgetRepository = budgetRepo,
                    scheduleRepository = scheduleRepo,
                    recurringExpenseRepository = recurringRepo,
                    expenseRepository = expenseRepo,
                    incomeRepository = incomeRepo,
                )

            // Toggle ON: refunds count in current and closed months, never in future
            val decWithRefunds = summaryUseCase(YearMonth(2026, 12), includeRefundsAsIncome = true)
            val novWithRefunds = summaryUseCase(YearMonth(2026, 11), includeRefundsAsIncome = true)
            assertEquals(1_385_631L, decWithRefunds.totalIncomeCents)
            assertEquals(1_385_631L, decWithRefunds.loggedIncomeCents)
            assertEquals(1_404_238L, novWithRefunds.totalIncomeCents)

            // Toggle OFF: refunds excluded from both current and closed months
            val decNoRefunds = summaryUseCase(YearMonth(2026, 12), includeRefundsAsIncome = false)
            val novNoRefunds = summaryUseCase(YearMonth(2026, 11), includeRefundsAsIncome = false)
            assertEquals(1_369_186L, decNoRefunds.totalIncomeCents)
            assertEquals(1_369_186L, decNoRefunds.loggedIncomeCents)
            assertEquals(1_400_683L, novNoRefunds.totalIncomeCents)

            // Forecast parity in Open Finance mode: excludes legacy recurring series and respects refund toggle
            val forecastOpenFinanceNoRefunds =
                forecastUseCase(
                    fromDate = LocalDate(2026, 12, 1),
                    monthsAhead = 3,
                    includeRecurringExpenses = false,
                    includeRefundsAsIncome = false,
                )
            assertEquals(1_369_186L, forecastOpenFinanceNoRefunds[0].incomeCents)
            assertEquals(0L, forecastOpenFinanceNoRefunds[1].recurringCents)
            assertEquals(0L, forecastOpenFinanceNoRefunds[2].recurringCents)
            assertEquals(1_250_000L, forecastOpenFinanceNoRefunds[1].incomeCents)
        }

    @Test
    fun forecastStopsProjectingEndedRecurringPlannedIncomeAfterEndYearMonth() =
        runTest {
            val budgetRepo = FakeBudgetRepository()
            val expenseRepo = FakeExpenseRepository()
            val scheduleRepo = FakeScheduleRepository()
            val recurringRepo = FakeRecurringExpenseRepository()
            val incomeRepo = FakeIncomeRepository()
            val plannedIncomeRepo = FakePlannedIncomeRepository()
            val createdAt = Instant.parse("2026-07-01T12:00:00Z")

            plannedIncomeRepo.upsert(
                PlannedIncome(
                    id = "pi-temp-contract",
                    name = "Contrato Temporário",
                    amountCents = 500_000L,
                    recurringMonthly = true,
                    expectedDay = 5,
                    startYearMonth = YearMonth(2026, 7),
                    endYearMonth = YearMonth(2026, 8),
                    createdAt = createdAt,
                ),
            )
            incomeRepo.upsert(
                IncomeEntry(
                    id = "inc-jul",
                    receivedAt = LocalDate(2026, 7, 5),
                    amountCents = 500_000L,
                    description = "Contrato Temporário",
                    kind = IncomeKind.INCOME,
                    createdAt = createdAt,
                ),
            )

            val summaryUseCase =
                ComputeMonthlySummaryUseCase(
                    budgetRepository = budgetRepo,
                    expenseRepository = expenseRepo,
                    scheduleRepository = scheduleRepo,
                    incomeRepository = incomeRepo,
                    now = { createdAt },
                    plannedIncomeRepository = plannedIncomeRepo,
                )
            val forecastUseCase =
                ComputeCashFlowForecastUseCase(
                    budgetRepository = budgetRepo,
                    scheduleRepository = scheduleRepo,
                    recurringExpenseRepository = recurringRepo,
                    expenseRepository = expenseRepo,
                    incomeRepository = incomeRepo,
                    plannedIncomeRepository = plannedIncomeRepo,
                    now = { createdAt },
                )

            val forecast = forecastUseCase(fromDate = LocalDate(2026, 7, 1), monthsAhead = 4)
            val augSummary = summaryUseCase(YearMonth(2026, 8))
            val sepSummary = summaryUseCase(YearMonth(2026, 9))

            // Jul & Aug include the contract; Sep & Oct drop to 0 after endYearMonth (2026-08).
            assertEquals(500_000L, forecast[0].incomeCents)
            assertEquals(500_000L, forecast[1].incomeCents)
            assertEquals(augSummary.totalIncomeCents, forecast[1].incomeCents)
            assertEquals(0L, forecast[2].incomeCents)
            assertEquals(sepSummary.totalIncomeCents, forecast[2].incomeCents)
            assertEquals(0L, forecast[3].incomeCents)
        }
}

private class FakeBudgetRepository : BudgetRepository {
    private val months = mutableMapOf<String, BudgetMonth>()
    private val allocations = mutableMapOf<String, List<BudgetAllocation>>()

    override suspend fun createOrUpdateMonth(
        yearMonth: YearMonth,
        incomeCents: Long,
    ): BudgetMonth {
        val key = yearMonth.toString()
        val value =
            months[key]?.copy(totalIncomeCents = incomeCents)
                ?: BudgetMonth("b-$key", yearMonth, incomeCents, Instant.parse("2026-01-01T00:00:00Z"))
        months[key] = value
        return value
    }

    override suspend fun findByYearMonth(yearMonth: YearMonth): BudgetMonth? = months[yearMonth.toString()]

    override suspend fun setAllocations(
        budgetMonthId: String,
        allocations: List<BudgetAllocation>,
    ) {
        this.allocations[budgetMonthId] = allocations
    }

    override suspend fun allocationsByBudgetMonth(budgetMonthId: String): List<BudgetAllocation> = allocations[budgetMonthId].orEmpty()

    override suspend fun listMonths(): List<YearMonth> = months.values.map { it.yearMonth }.sortedDescending()
}

private class FakeExpenseRepository : ExpenseRepository {
    private val expenses = mutableListOf<Expense>()

    override suspend fun upsert(expense: Expense) {
        expenses.removeAll { it.id == expense.id }
        expenses.add(expense)
    }

    override suspend fun delete(id: String) {
        expenses.removeAll { it.id == id }
    }

    override suspend fun getById(id: String): Expense? = expenses.find { it.id == id }

    override suspend fun byMonth(yearMonth: YearMonth): List<Expense> = expenses.filter { YearMonth.fromDate(it.occurredAt) == yearMonth }

    override suspend fun byMonthPaged(
        yearMonth: YearMonth,
        limit: Long,
        offset: Long,
    ): List<Expense> {
        return byMonth(yearMonth)
            .sortedByDescending { it.occurredAt.toString() + it.createdAt.toString() }
            .drop(offset.toInt())
            .take(limit.toInt())
    }

    override suspend fun search(
        yearMonth: YearMonth,
        categoryId: String?,
        query: String?,
    ): List<Expense> = byMonth(yearMonth)

    override suspend fun deleteFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
    ) {
        expenses.removeAll {
            it.occurredAt > fromDateExclusive &&
                it.recurrenceType == RecurrenceType.MONTHLY &&
                it.scheduleItemId == null &&
                it.recurrenceSeriesId == seriesId
        }
    }

    override suspend fun deleteRecurringFromOccurrence(
        expenseId: String,
        occurrenceDate: LocalDate,
        seriesId: String,
        lastActiveMonth: YearMonth,
    ) {
        expenses.removeAll {
            it.recurrenceSeriesId == seriesId &&
                it.scheduleItemId == null &&
                (it.id == expenseId || it.occurredAt > occurrenceDate)
        }
    }

    override suspend fun updateFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
        newTemplate: Expense,
    ) {
        val updated =
            expenses.map {
                if (
                    it.occurredAt > fromDateExclusive &&
                    it.recurrenceType == RecurrenceType.MONTHLY &&
                    it.scheduleItemId == null &&
                    it.recurrenceSeriesId == seriesId
                ) {
                    it.copy(
                        categoryId = newTemplate.categoryId,
                        amountCents = newTemplate.amountCents,
                        note = newTemplate.note,
                        merchant = newTemplate.merchant,
                        paymentMethod = newTemplate.paymentMethod,
                    )
                } else {
                    it
                }
            }
        expenses.clear()
        expenses.addAll(updated)
    }

    override suspend fun monthlySpentByCategory(yearMonth: YearMonth): Map<String, Long> =
        byMonth(yearMonth).groupBy {
            it.categoryId
        }.mapValues { it.value.sumOf(Expense::amountCents) }

    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf(Expense::amountCents)
}

private class FakeScheduleRepository : ScheduleRepository {
    val commitments = mutableMapOf<String, Long>()
    private val byId = mutableMapOf<String, PaymentScheduleItem>()
    val items: List<PaymentScheduleItem> get() = byId.values.toList()

    override suspend fun upsert(item: PaymentScheduleItem) {
        byId[item.id] = item
    }

    override suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<PaymentScheduleItem> {
        val realItems = byId.values.filter { it.dueDate >= from && it.dueDate <= to }
        if (commitments.isEmpty()) return realItems
        val synthetic =
            commitments.mapNotNull { (ymStr, cents) ->
                val ym = runCatching { YearMonth.parse(ymStr) }.getOrNull() ?: return@mapNotNull null
                val due = LocalDate(ym.year, ym.month, 1)
                if (due >= from && due <= to) {
                    PaymentScheduleItem(
                        id = "stub-$ymStr",
                        kind = ScheduleKind.SUBSCRIPTION,
                        refId = "stub-$ymStr",
                        categoryId = "cat-stub",
                        dueDate = due,
                        amountCents = cents,
                        status = ScheduleStatus.DUE,
                    )
                } else {
                    null
                }
            }
        return realItems + synthetic
    }

    override suspend fun findByRefAndDate(
        refId: String,
        dueDate: LocalDate,
    ): PaymentScheduleItem? =
        byId.values.find {
            it.refId == refId && it.dueDate == dueDate
        }

    override suspend fun findById(id: String): PaymentScheduleItem? = byId[id]

    override suspend fun deleteByRefAndKindFromDate(
        refId: String,
        kind: ScheduleKind,
        fromDateInclusive: LocalDate,
    ) {
        byId.values.removeAll { it.refId == refId && it.kind == kind && it.dueDate >= fromDateInclusive }
    }

    override suspend fun markStatus(
        id: String,
        status: ScheduleStatus,
        paidAtIso: String?,
    ) {}

    override suspend fun commitmentsForMonth(yearMonth: YearMonth): Long {
        commitments[yearMonth.toString()]?.let { return it }
        val (from, to) = monthBounds(yearMonth)
        return commitmentsForDateRange(from, to)
    }

    override suspend fun commitmentsForDateRange(
        from: LocalDate,
        to: LocalDate,
    ): Long =
        byId.values
            .filter { it.status == ScheduleStatus.DUE && it.dueDate >= from && it.dueDate <= to }
            .sumOf { it.amountCents }
}

private class FakeRecurringExpenseRepository : RecurringExpenseRepository {
    private val series = mutableMapOf<String, RecurringExpenseSeries>()

    override suspend fun upsert(series: RecurringExpenseSeries) {
        this.series[series.id] = series
    }

    override suspend fun findById(id: String): RecurringExpenseSeries? = series[id]

    override suspend fun activeForMonth(yearMonth: YearMonth): List<RecurringExpenseSeries> =
        series.values.filter {
            it.startYearMonth <= yearMonth && (it.endYearMonth == null || it.endYearMonth >= yearMonth)
        }

    override suspend fun endBefore(
        id: String,
        lastActiveMonth: YearMonth,
    ) {
        series[id]?.let { series[id] = it.copy(active = false, endYearMonth = lastActiveMonth) }
    }
}

private class FakeInstallmentRepository : InstallmentRepository {
    private val plans = mutableListOf<InstallmentPlan>()

    override suspend fun upsert(plan: InstallmentPlan) {
        plans.removeAll { it.id == plan.id }
        plans.add(plan)
    }

    override suspend fun deactivate(id: String) {
        val index = plans.indexOfFirst { it.id == id }
        if (index >= 0) plans[index] = plans[index].copy(active = false)
    }

    override suspend fun list(): List<InstallmentPlan> = plans.toList()

    override suspend fun listActive(): List<InstallmentPlan> = plans.filter { it.active }
}

private class FakeSubscriptionRepository : SubscriptionRepository {
    private val subscriptions = mutableListOf<Subscription>()

    override suspend fun upsert(subscription: Subscription) {
        subscriptions.removeAll { it.id == subscription.id }
        subscriptions.add(subscription)
    }

    override suspend fun deactivate(id: String) {
        val index = subscriptions.indexOfFirst { it.id == id }
        if (index >= 0) subscriptions[index] = subscriptions[index].copy(active = false)
    }

    override suspend fun list(): List<Subscription> = subscriptions.toList()

    override suspend fun listActive(): List<Subscription> = subscriptions.filter { it.active }
}

private class FakeSettingsRepository : SettingsRepository {
    private val values = mutableMapOf<String, String>()

    override suspend fun getString(key: String): String? = values[key]

    override suspend fun setString(
        key: String,
        value: String,
    ) {
        values[key] = value
    }
}

private class FakeIncomeRepository : IncomeRepository {
    private val entries = mutableListOf<IncomeEntry>()

    override suspend fun upsert(entry: IncomeEntry) {
        entries.removeAll { it.id == entry.id }
        entries.add(entry)
    }

    override suspend fun delete(id: String) {
        entries.removeAll { it.id == id }
    }

    override suspend fun getById(id: String): IncomeEntry? = entries.find { it.id == id }

    override suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry> =
        entries.filter { YearMonth.fromDate(it.receivedAt) == yearMonth }

    override suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<IncomeEntry> = entries.filter { it.receivedAt >= from && it.receivedAt <= to }

    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf { it.amountCents }

    override suspend fun totalByDateRange(
        from: LocalDate,
        to: LocalDate,
    ): Long = byDateRange(from, to).sumOf { it.amountCents }
}

private class FakePlannedIncomeRepository : PlannedIncomeRepository {
    private val items = mutableListOf<PlannedIncome>()

    override suspend fun upsert(item: PlannedIncome) {
        items.removeAll { it.id == item.id }
        items.add(item)
    }

    override suspend fun delete(id: String) {
        items.removeAll { it.id == id }
    }

    override suspend fun findById(id: String): PlannedIncome? = items.find { it.id == id }

    override suspend fun list(): List<PlannedIncome> = items.toList()

    override suspend fun listActive(): List<PlannedIncome> = items.filter { it.active }
}
