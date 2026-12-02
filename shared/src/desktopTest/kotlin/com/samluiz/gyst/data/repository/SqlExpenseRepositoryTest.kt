package com.samluiz.gyst.data.repository

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.RecurringExpenseSeries
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class SqlExpenseRepositoryTest {
    private lateinit var driver: SqlDriver
    private lateinit var holder: DatabaseHolder
    private lateinit var expenses: SqlExpenseRepository
    private lateinit var recurring: SqlRecurringExpenseRepository

    @BeforeTest
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        GystDatabase.Schema.create(driver)
        holder =
            DatabaseHolder(
                initialDriver = driver,
                driverFactory =
                    object : SqlDriverFactory {
                        override fun createDriver(): SqlDriver = error("Test does not reload the database")
                    },
            )
        expenses = SqlExpenseRepository(holder)
        recurring = SqlRecurringExpenseRepository(holder)
        runTest {
            SqlCategoryRepository(holder).upsert(Category("home", "Moradia", CategoryType.ESSENTIAL))
        }
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun ordinaryExpenseSupportsCreateReadUpdateAndDelete() =
        runTest {
            val original = expense("expense-1", LocalDate(2026, 7, 5), 100_00)
            expenses.upsert(original)
            assertEquals(original, expenses.getById(original.id))

            val updated = original.copy(amountCents = 125_50, note = "Mercado")
            expenses.upsert(updated)
            assertEquals(updated, expenses.getById(original.id))

            expenses.delete(original.id)
            assertNull(expenses.getById(original.id))
        }

    @Test
    fun deletingFirstRecurringOccurrenceRemovesSeriesWithoutInvalidEndMonth() =
        runTest {
            recurring.upsert(
                RecurringExpenseSeries(
                    id = "series-1",
                    startYearMonth = YearMonth(2026, 7),
                    endYearMonth = null,
                    dayOfMonth = 5,
                    amountCents = 100_00,
                    categoryId = "home",
                    note = "Internet",
                    merchant = null,
                    paymentMethod = PaymentMethod.DEBIT,
                    active = true,
                ),
            )
            expenses.upsert(expense("july", LocalDate(2026, 7, 5), 100_00, "series-1"))
            expenses.upsert(expense("august", LocalDate(2026, 8, 5), 100_00, "series-1"))

            expenses.deleteRecurringFromOccurrence(
                expenseId = "july",
                occurrenceDate = LocalDate(2026, 7, 5),
                seriesId = "series-1",
                lastActiveMonth = YearMonth(2026, 6),
            )

            assertNull(expenses.getById("july"))
            assertNull(expenses.getById("august"))
            assertNull(recurring.findById("series-1"))
        }

    @Test
    fun creditCardAndCreditExpenseRoundTripWorks() =
        runTest {
            val cards = SqlCreditCardRepository(holder)
            val card = CreditCard(id = "card-1", name = "Nubank", closingDay = 25, dueDay = 5, active = true)
            cards.upsert(card)
            assertEquals(listOf(card), cards.listActive())

            val creditExpense =
                expense("exp-credit", LocalDate(2026, 7, 15), 250_00).copy(
                    paymentMethod = PaymentMethod.CREDIT,
                    creditCardId = card.id,
                )
            expenses.upsert(creditExpense)
            val loaded = expenses.getById("exp-credit")
            assertEquals(PaymentMethod.CREDIT, loaded?.paymentMethod)
            assertEquals(card.id, loaded?.creditCardId)

            cards.deactivate(card.id)
            assertEquals(emptyList(), cards.listActive())
        }

    @Test
    fun incomeRepositoryTracksMonthlyInflows() =
        runTest {
            val incomes = SqlIncomeRepository(holder)
            val salary =
                IncomeEntry(
                    id = "inc-1",
                    receivedAt = LocalDate(2026, 7, 5),
                    amountCents = 500_000,
                    description = "Salario",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-07-05T08:00:00Z"),
                )
            val refund =
                IncomeEntry(
                    id = "inc-2",
                    receivedAt = LocalDate(2026, 7, 18),
                    amountCents = 15_000,
                    description = "Estorno",
                    kind = IncomeKind.REFUND,
                    createdAt = Instant.parse("2026-07-18T12:00:00Z"),
                )
            incomes.upsert(salary)
            incomes.upsert(refund)

            assertEquals(2, incomes.byMonth(YearMonth(2026, 7)).size)
            assertEquals(515_000L, incomes.monthlyTotal(YearMonth(2026, 7)))

            incomes.delete(refund.id)
            assertEquals(500_000L, incomes.monthlyTotal(YearMonth(2026, 7)))
        }

    @Test
    fun orphanDueSchedulesAreExcludedFromCommitmentsAndPurged() =
        runTest {
            val subs = SqlSubscriptionRepository(holder)
            val insts = SqlInstallmentRepository(holder)
            val schedules = SqlScheduleRepository(holder)

            // Active future plan (starts 2027-01) that still had a stale DUE schedule in 2026-12
            insts.upsert(
                InstallmentPlan(
                    id = "inst-luiza",
                    name = "Magazine Luiza",
                    totalInstallments = 21,
                    totalAmountCents = 388_899L,
                    monthlyAmountCents = 18_519L,
                    startYearMonth = YearMonth(2027, 1),
                    endYearMonth = YearMonth(2028, 9),
                    categoryId = "home",
                    active = true,
                ),
            )
            // Deactivated plan that still had a leftover DUE schedule in 2026-12
            insts.upsert(
                InstallmentPlan(
                    id = "inst-cancelled",
                    name = "Anuidade Diferenci01/12",
                    totalInstallments = 12,
                    totalAmountCents = 9_660L,
                    monthlyAmountCents = 805L,
                    startYearMonth = YearMonth(2026, 12),
                    endYearMonth = YearMonth(2027, 11),
                    categoryId = "home",
                    active = false,
                ),
            )
            subs.upsert(
                Subscription(
                    id = "sub-active",
                    name = "Aluguel (Pais)",
                    amountCents = 55_195L,
                    billingDay = 27,
                    categoryId = "home",
                    active = true,
                    startYearMonth = YearMonth(2026, 12),
                ),
            )

            schedules.upsert(
                PaymentScheduleItem(
                    id = "sch-stale-before-start",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = "inst-luiza",
                    categoryId = "home",
                    dueDate = LocalDate(2026, 12, 10),
                    amountCents = 18_519L,
                    status = ScheduleStatus.DUE,
                ),
            )
            schedules.upsert(
                PaymentScheduleItem(
                    id = "sch-valid-jan",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = "inst-luiza",
                    categoryId = "home",
                    dueDate = LocalDate(2027, 1, 10),
                    amountCents = 18_519L,
                    status = ScheduleStatus.DUE,
                ),
            )
            schedules.upsert(
                PaymentScheduleItem(
                    id = "sch-cancelled-plan",
                    kind = ScheduleKind.INSTALLMENT,
                    refId = "inst-cancelled",
                    categoryId = "home",
                    dueDate = LocalDate(2026, 12, 10),
                    amountCents = 805L,
                    status = ScheduleStatus.DUE,
                ),
            )
            schedules.upsert(
                PaymentScheduleItem(
                    id = "sch-valid-sub",
                    kind = ScheduleKind.SUBSCRIPTION,
                    refId = "sub-active",
                    categoryId = "home",
                    dueDate = LocalDate(2026, 12, 27),
                    amountCents = 55_195L,
                    status = ScheduleStatus.DUE,
                ),
            )

            // 2026-12 counts ONLY the active subscription (55_195), ignoring both orphan installment items
            assertEquals(55_195L, schedules.commitmentsForMonth(YearMonth(2026, 12)))
            assertEquals(18_519L, schedules.commitmentsForMonth(YearMonth(2027, 1)))
            assertEquals(1, schedules.byDateRange(LocalDate(2026, 12, 1), LocalDate(2026, 12, 31)).size)

            schedules.deleteOrphanDue()
            assertNull(schedules.findById("sch-stale-before-start"))
            assertNull(schedules.findById("sch-cancelled-plan"))
            assertEquals(18_519L, schedules.findById("sch-valid-jan")?.amountCents)
            assertEquals(55_195L, schedules.findById("sch-valid-sub")?.amountCents)
        }

    private fun expense(
        id: String,
        occurredAt: LocalDate,
        amountCents: Long,
        seriesId: String? = null,
    ) = Expense(
        id = id,
        occurredAt = occurredAt,
        amountCents = amountCents,
        categoryId = "home",
        note = "Expense",
        paymentMethod = PaymentMethod.DEBIT,
        recurrenceType = if (seriesId == null) RecurrenceType.ONE_TIME else RecurrenceType.MONTHLY,
        createdAt = Instant.parse("2026-07-01T00:00:00Z"),
        recurrenceSeriesId = seriesId,
    )
}
