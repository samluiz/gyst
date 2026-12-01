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
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.RecurringExpenseSeries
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
