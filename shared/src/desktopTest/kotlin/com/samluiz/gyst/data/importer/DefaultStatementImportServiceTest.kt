package com.samluiz.gyst.data.importer

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.data.repository.DatabaseHolder
import com.samluiz.gyst.data.repository.SqlCategoryRepository
import com.samluiz.gyst.data.repository.SqlCreditCardRepository
import com.samluiz.gyst.data.repository.SqlDriverFactory
import com.samluiz.gyst.data.repository.SqlExpenseRepository
import com.samluiz.gyst.data.repository.SqlIncomeRepository
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.importer.StatementFilePayload
import com.samluiz.gyst.domain.importer.StatementFilePickResult
import com.samluiz.gyst.domain.importer.StatementFilePickerService
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.YearMonth
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class DefaultStatementImportServiceTest {
    private lateinit var driver: SqlDriver
    private lateinit var holder: DatabaseHolder
    private lateinit var categories: SqlCategoryRepository
    private lateinit var expenses: SqlExpenseRepository
    private lateinit var incomes: SqlIncomeRepository
    private lateinit var cards: SqlCreditCardRepository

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
        expenses = SqlExpenseRepository(holder)
        incomes = SqlIncomeRepository(holder)
        cards = SqlCreditCardRepository(holder)
        runTest {
            categories.upsert(Category("cat-food", "Alimentação", CategoryType.VARIABLE))
            categories.upsert(Category("cat-other", "Outros", CategoryType.VARIABLE))
            cards.upsert(CreditCard("card-nu", "Nubank", 25, 5, true))
        }
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun detectsDuplicatesLearnsCategoryAndImportsExpensesAndInflows() =
        runTest {
            expenses.upsert(
                Expense(
                    id = "existing-1",
                    occurredAt = LocalDate(2026, 7, 5),
                    amountCents = 4_590L,
                    categoryId = "cat-food",
                    note = "Padaria Central",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-07-05T10:00:00Z"),
                ),
            )
            val csv =
                """
                Data,Valor,Descrição
                05/07/2026,-45.90,Padaria Central
                07/07/2026,-32.00,Padaria Central
                01/07/2026,5000.00,Salario
                """.trimIndent()
            val picker =
                object : StatementFilePickerService {
                    override val isAvailable: Boolean = true

                    override suspend fun pickStatementFile(): StatementFilePickResult =
                        StatementFilePickResult.Selected(StatementFilePayload("extrato.csv", csv))
                }
            val service = DefaultStatementImportService(picker, categories, expenses, incomes)

            service.pickAndParseFile()
            val state = service.state.value
            assertEquals(3, state.items.size)
            assertTrue(state.items[0].isPossibleDuplicate)
            assertFalse(state.items[0].selected)
            assertFalse(state.items[1].isPossibleDuplicate)
            assertTrue(state.items[1].selected)
            assertEquals("cat-food", state.items[1].categoryId)
            assertTrue(state.items[2].selected)

            assertTrue(service.importSelected())
            assertEquals(2, expenses.byMonth(YearMonth(2026, 7)).size)
            assertEquals(1, incomes.byMonth(YearMonth(2026, 7)).size)
            assertEquals(500_000L, incomes.monthlyTotal(YearMonth(2026, 7)))
        }
}
