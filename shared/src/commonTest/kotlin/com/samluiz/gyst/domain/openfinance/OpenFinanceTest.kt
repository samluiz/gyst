package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.data.openfinance.DefaultOpenFinanceSyncService
import com.samluiz.gyst.data.openfinance.PluggyOpenFinanceClient
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class OpenFinanceTest {
    @Test
    fun parsesExactJsonDecimalsWithoutFloatingPoint() {
        assertEquals(0L, parseExactJsonDecimalToCents("0"))
        assertEquals(4590L, parseExactJsonDecimalToCents("45.9"))
        assertEquals(-12050L, parseExactJsonDecimalToCents("-120.50"))
        assertEquals(100000L, parseExactJsonDecimalToCents("1000"))
        assertEquals(1235L, parseExactJsonDecimalToCents("12.346"))
        assertNull(parseExactJsonDecimalToCents("abc"))
    }

    @Test
    fun parsesItemIdsAcrossNewlinesCommasAndSpaces() {
        val ids = parseOpenFinanceItemIds("id-1\nid-2, id-3; id-1  id-4")
        assertEquals(listOf("id-1", "id-2", "id-3", "id-4"), ids)
    }

    @Test
    fun mapsCreditCardBankInflowsNoiseInstallmentsAndDuplicates() {
        val categories =
            listOf(
                Category("cat-market", "Mercado", CategoryType.VARIABLE),
                Category("cat-food", "Delivery", CategoryType.VARIABLE),
                Category("cat-other", "Outros", CategoryType.VARIABLE),
            )
        val accounts =
            mapOf(
                "acc-credit" to
                    OpenFinanceAccount(
                        id = "acc-credit",
                        itemId = "item-1",
                        institutionName = "Nubank",
                        name = "Cartão Nubank",
                        type = OpenFinanceAccountType.CREDIT,
                        mappedCreditCardId = "card-nu",
                    ),
                "acc-bank" to
                    OpenFinanceAccount(
                        id = "acc-bank",
                        itemId = "item-1",
                        institutionName = "Nubank",
                        name = "Conta Nubank",
                        type = OpenFinanceAccountType.BANK,
                    ),
            )
        val existingExpenses =
            listOf(
                Expense(
                    id = "exp-existing",
                    occurredAt = LocalDate(2026, 11, 28),
                    amountCents = 4_500L,
                    categoryId = "cat-food",
                    note = "iFood",
                    merchant = "iFood",
                    paymentMethod = PaymentMethod.CREDIT,
                    createdAt = Instant.parse("2026-11-28T12:00:00Z"),
                ),
            )
        val transactions =
            listOf(
                // Already imported externalId -> completely filtered out
                OpenFinanceTransaction(
                    externalId = "tx-already-imported",
                    accountId = "acc-credit",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 20),
                    description = "Old Coffee",
                    amountCents = 1_200L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                // Credit card installment purchase -> EXPENSE + CREDIT + linked card + (3/10) + Groceries -> Mercado
                OpenFinanceTransaction(
                    externalId = "tx-installment",
                    accountId = "acc-credit",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 29),
                    description = "Supermercado X",
                    amountCents = 25_000L,
                    direction = OpenFinanceDirection.DEBIT,
                    providerCategory = "Groceries",
                    installmentNumber = 3,
                    totalInstallments = 10,
                ),
                // Credit card invoice payment -> marked noise & unselected
                OpenFinanceTransaction(
                    externalId = "tx-bill-paid-credit",
                    accountId = "acc-credit",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 29),
                    description = "Pagamento recebido",
                    amountCents = 100_000L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
                // Bank checking bill payment when credit card connected -> marked noise & unselected
                OpenFinanceTransaction(
                    externalId = "tx-bill-paid-bank",
                    accountId = "acc-bank",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 29),
                    description = "Pagamento de fatura Nubank",
                    amountCents = 100_000L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                // Heuristic duplicate of existing iFood expense -> unselected & flagged duplicate
                OpenFinanceTransaction(
                    externalId = "tx-dup-ifood",
                    accountId = "acc-credit",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 28),
                    description = "iFood",
                    amountCents = 4_500L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                // Bank Pix inflow -> INCOME & selected
                OpenFinanceTransaction(
                    externalId = "tx-salary",
                    accountId = "acc-bank",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 30),
                    description = "Pix recebido Salário",
                    amountCents = 500_000L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
            )

        val review =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = transactions,
                accountsById = accounts,
                alreadyImportedExternalIds = setOf("tx-already-imported"),
                existingExpenses = existingExpenses,
                existingIncomes = emptyList(),
                categories = categories,
                hasConnectedCreditCard = true,
            )

        assertEquals(5, review.size)
        val byId = review.associateBy { it.transaction.externalId }

        val inst = byId["tx-installment"]!!
        assertTrue(inst.selected)
        assertEquals(StatementRowKind.EXPENSE, inst.kind)
        assertEquals(PaymentMethod.CREDIT, inst.paymentMethod)
        assertEquals("card-nu", inst.creditCardId)
        assertEquals("cat-market", inst.categoryId)
        assertEquals("Supermercado X (3/10)", inst.transaction.description)

        assertTrue(byId["tx-bill-paid-credit"]!!.isInvoiceNoise)
        assertFalse(byId["tx-bill-paid-credit"]!!.selected)

        assertTrue(byId["tx-bill-paid-bank"]!!.isInvoiceNoise)
        assertFalse(byId["tx-bill-paid-bank"]!!.selected)

        assertTrue(byId["tx-dup-ifood"]!!.isPossibleDuplicate)
        assertFalse(byId["tx-dup-ifood"]!!.selected)

        val salary = byId["tx-salary"]!!
        assertTrue(salary.selected)
        assertEquals(StatementRowKind.INCOME, salary.kind)
    }

    @Test
    fun directAutoImportIsIdempotentAndLiveSyncRespectsThrottle() =
        runTest {
            var clockEpoch = Instant.parse("2026-12-01T12:00:00Z")
            val secretStore = InMemorySecretStore()
            val settings = InMemorySettingsRepository()
            val openFinanceRepo = InMemoryOpenFinanceRepository()
            val expenses = InMemoryExpenseRepository()
            val incomes = InMemoryIncomeRepository()
            val categories = InMemoryCategoryRepository(listOf(Category("cat-1", "Mercado", CategoryType.VARIABLE)))
            val cards = InMemoryCreditCardRepository(listOf(CreditCard("card-nu", "Nubank", 25, 5, true)))
            var nextId = 1

            val provider = FakeOpenFinanceProvider()
            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = openFinanceRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = expenses,
                    incomeRepository = incomes,
                    now = { clockEpoch },
                    idFactory = { prefix -> "${prefix}_${nextId++}" },
                )

            val connected =
                service.saveConfigAndDiscoverAccounts(
                    clientId = "client-123",
                    clientSecret = "secret-xyz",
                    itemIds = listOf("item-nu"),
                    autoImportWithoutReview = true,
                    liveAutoSyncEnabled = true,
                )
            assertTrue(connected)
            assertEquals("secret-xyz", secretStore.readApiKey("open_finance_pluggy_secret"))
            assertEquals(2, service.state.value.accounts.size)
            assertEquals("card-nu", service.state.value.accounts.first { it.type == OpenFinanceAccountType.CREDIT }.mappedCreditCardId)

            val firstSync = service.syncNow()
            assertTrue(firstSync)
            assertEquals(1, expenses.stored.size)
            assertEquals(1, incomes.stored.size)
            assertEquals("card-nu", expenses.stored.first().creditCardId)
            assertEquals(1L, service.importRevision.value)
            assertTrue(service.state.value.pendingReview.isEmpty())

            // Re-syncing immediately must NOT duplicate previously imported transactions
            val secondSync = service.syncNow()
            assertTrue(secondSync)
            assertEquals(1, expenses.stored.size)
            assertEquals(1, incomes.stored.size)

            // Live sync throttles calls within minIntervalSeconds
            assertTrue(service.syncIfLiveEnabled(minIntervalSeconds = 180L))
            assertFalse(service.syncIfLiveEnabled(minIntervalSeconds = 180L))
            clockEpoch = Instant.parse("2026-12-01T12:05:00Z")
            assertTrue(service.syncIfLiveEnabled(minIntervalSeconds = 180L))
        }

    @Test
    fun pluggyClientParsesAuthItemAccountsAndTransactions() =
        runTest {
            val mockEngine =
                MockEngine { request ->
                    val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    when (request.url.encodedPath) {
                        "/auth" -> respond("""{"apiKey":"pluggy-jwt-1"}""", HttpStatusCode.OK, jsonHeaders)
                        "/items/item-1" ->
                            respond(
                                """{"id":"item-1","status":"UPDATED","connector":{"name":"Nubank"}}""",
                                HttpStatusCode.OK,
                                jsonHeaders,
                            )
                        "/accounts" ->
                            respond(
                                """{"results":[{"id":"acc-1","itemId":"item-1","type":"CREDIT","name":"Cartão","balance":450.25}]}""",
                                HttpStatusCode.OK,
                                jsonHeaders,
                            )
                        "/transactions" ->
                            respond(
                                """
                                {
                                  "total": 1,
                                  "totalPages": 1,
                                  "page": 1,
                                  "results": [
                                    {
                                      "id": "tx-1",
                                      "accountId": "acc-1",
                                      "date": "2026-12-01T10:00:00.000Z",
                                      "description": "Padaria Central",
                                      "amount": 18.5,
                                      "type": "DEBIT",
                                      "category": "Eating out",
                                      "creditCardMetadata": {"installmentNumber": 1, "totalInstallments": 2}
                                    }
                                  ]
                                }
                                """.trimIndent(),
                                HttpStatusCode.OK,
                                jsonHeaders,
                            )
                        else -> respond("""{"message":"not found"}""", HttpStatusCode.NotFound, jsonHeaders)
                    }
                }
            val client = PluggyOpenFinanceClient(httpClient = HttpClient(mockEngine))
            val apiKey = client.authenticate("cid", "csec")
            assertEquals("pluggy-jwt-1", apiKey)

            val item = client.fetchItem(apiKey, "item-1")
            assertEquals("Nubank", item.institutionName)

            val accounts = client.fetchAccounts(apiKey, item)
            assertEquals(1, accounts.size)
            assertEquals(45_025L, accounts.first().balanceCents)
            assertEquals(OpenFinanceAccountType.CREDIT, accounts.first().type)

            val txs = client.fetchTransactions(apiKey, accounts.first(), LocalDate(2026, 11, 1), LocalDate(2026, 12, 1))
            assertEquals(1, txs.size)
            assertEquals(1_850L, txs.first().amountCents)
            assertEquals(OpenFinanceDirection.DEBIT, txs.first().direction)
            assertEquals(1, txs.first().installmentNumber)
            assertEquals(2, txs.first().totalInstallments)
        }
}

private class FakeOpenFinanceProvider : OpenFinanceProvider {
    override val id: OpenFinanceProviderId = OpenFinanceProviderId.PLUGGY

    override suspend fun authenticate(
        clientId: String,
        clientSecret: String,
    ): String = "fake-api-key"

    override suspend fun fetchItem(
        apiKey: String,
        itemId: String,
    ): OpenFinanceItemInfo = OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")

    override suspend fun fetchAccounts(
        apiKey: String,
        item: OpenFinanceItemInfo,
    ): List<OpenFinanceAccount> =
        listOf(
            OpenFinanceAccount("acc-nu-bank", item.itemId, "Nubank", "Conta", type = OpenFinanceAccountType.BANK),
            OpenFinanceAccount("acc-nu-card", item.itemId, "Nubank", "Cartão", type = OpenFinanceAccountType.CREDIT),
        )

    override suspend fun fetchTransactions(
        apiKey: String,
        account: OpenFinanceAccount,
        fromDate: LocalDate,
        toDate: LocalDate,
    ): List<OpenFinanceTransaction> =
        when (account.type) {
            OpenFinanceAccountType.CREDIT ->
                listOf(
                    OpenFinanceTransaction(
                        externalId = "ext-card-1",
                        accountId = account.id,
                        itemId = account.itemId,
                        institutionName = account.institutionName,
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 12, 1),
                        description = "Mercado",
                        amountCents = 8_990L,
                        direction = OpenFinanceDirection.DEBIT,
                    ),
                )
            OpenFinanceAccountType.BANK ->
                listOf(
                    OpenFinanceTransaction(
                        externalId = "ext-bank-1",
                        accountId = account.id,
                        itemId = account.itemId,
                        institutionName = account.institutionName,
                        accountType = OpenFinanceAccountType.BANK,
                        date = LocalDate(2026, 12, 1),
                        description = "Pix recebido Salário",
                        amountCents = 1_200_000L,
                        direction = OpenFinanceDirection.CREDIT,
                    ),
                )
            else -> emptyList()
        }
}

private class InMemorySecretStore : AdvisorSecretStore {
    private val map = mutableMapOf<String, String>()

    override suspend fun readApiKey(): String? = map["default"]

    override suspend fun readApiKey(profileId: String): String? = map[profileId]

    override suspend fun writeApiKey(apiKey: String) {
        map["default"] = apiKey
    }

    override suspend fun writeApiKey(
        profileId: String,
        apiKey: String,
    ) {
        map[profileId] = apiKey
    }

    override suspend fun clearApiKey() {
        map.remove("default")
    }

    override suspend fun clearApiKey(profileId: String) {
        map.remove(profileId)
    }

    override suspend fun clearAllApiKeys() {
        map.clear()
    }
}

private class InMemorySettingsRepository : SettingsRepository {
    private val map = mutableMapOf<String, String>()

    override suspend fun getString(key: String): String? = map[key]

    override suspend fun setString(
        key: String,
        value: String,
    ) {
        map[key] = value
    }
}

private class InMemoryOpenFinanceRepository : OpenFinanceRepository {
    private val ids = mutableSetOf<String>()

    override suspend fun listImportedExternalIds(provider: OpenFinanceProviderId): Set<String> = ids.toSet()

    override suspend fun recordImportedTransaction(
        externalId: String,
        provider: OpenFinanceProviderId,
        accountId: String,
        targetKind: String,
        targetId: String,
        importedAt: Instant,
    ) {
        ids += externalId
    }
}

private class InMemoryCategoryRepository(
    private val items: List<Category>,
) : CategoryRepository {
    override suspend fun list(): List<Category> = items

    override suspend fun upsert(category: Category) = Unit

    override suspend fun delete(id: String) = Unit

    override suspend fun usageCount(id: String): Long = 0L
}

private class InMemoryCreditCardRepository(
    private val cards: List<CreditCard>,
) : CreditCardRepository {
    override suspend fun list(): List<CreditCard> = cards

    override suspend fun listActive(): List<CreditCard> = cards.filter { it.active }

    override suspend fun upsert(card: CreditCard) = Unit

    override suspend fun deactivate(id: String) = Unit
}

private class InMemoryExpenseRepository : ExpenseRepository {
    val stored = mutableListOf<Expense>()

    override suspend fun upsert(expense: Expense) {
        stored.removeAll { it.id == expense.id }
        stored += expense
    }

    override suspend fun delete(id: String) {
        stored.removeAll { it.id == id }
    }

    override suspend fun getById(id: String): Expense? = stored.firstOrNull { it.id == id }

    override suspend fun listAll(): List<Expense> = stored.toList()

    override suspend fun byMonth(yearMonth: YearMonth): List<Expense> = stored.filter { YearMonth.fromDate(it.occurredAt) == yearMonth }

    override suspend fun byMonthPaged(
        yearMonth: YearMonth,
        limit: Long,
        offset: Long,
    ): List<Expense> = byMonth(yearMonth).drop(offset.toInt()).take(limit.toInt())

    override suspend fun search(
        yearMonth: YearMonth,
        categoryId: String?,
        query: String?,
    ): List<Expense> = byMonth(yearMonth)

    override suspend fun deleteFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
    ) = Unit

    override suspend fun deleteRecurringFromOccurrence(
        expenseId: String,
        occurrenceDate: LocalDate,
        seriesId: String,
        lastActiveMonth: YearMonth,
    ) = Unit

    override suspend fun updateFutureRecurringBySeries(
        fromDateExclusive: LocalDate,
        seriesId: String,
        newTemplate: Expense,
    ) = Unit

    override suspend fun monthlySpentByCategory(yearMonth: YearMonth): Map<String, Long> = emptyMap()

    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf { it.amountCents }
}

private class InMemoryIncomeRepository : IncomeRepository {
    val stored = mutableListOf<IncomeEntry>()

    override suspend fun upsert(entry: IncomeEntry) {
        stored.removeAll { it.id == entry.id }
        stored += entry
    }

    override suspend fun delete(id: String) {
        stored.removeAll { it.id == id }
    }

    override suspend fun getById(id: String): IncomeEntry? = stored.firstOrNull { it.id == id }

    override suspend fun listAll(): List<IncomeEntry> = stored.toList()

    override suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry> = stored.filter { YearMonth.fromDate(it.receivedAt) == yearMonth }

    override suspend fun monthlyTotal(yearMonth: YearMonth): Long = byMonth(yearMonth).sumOf { it.amountCents }
}
