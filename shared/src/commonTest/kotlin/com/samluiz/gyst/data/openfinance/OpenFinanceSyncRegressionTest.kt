package com.samluiz.gyst.data.openfinance

import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceDirection
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
import com.samluiz.gyst.domain.openfinance.OpenFinanceErrorCode
import com.samluiz.gyst.domain.openfinance.OpenFinanceImportedRecord
import com.samluiz.gyst.domain.openfinance.OpenFinanceInvestment
import com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo
import com.samluiz.gyst.domain.openfinance.OpenFinanceProvider
import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderException
import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderId
import com.samluiz.gyst.domain.openfinance.OpenFinanceRepository
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransaction
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.SavingsRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import com.samluiz.gyst.presentation.StoreSavingsActions
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class OpenFinanceSyncRegressionTest {
    @Test
    fun pluggyClientThrowsOnInvestmentsAndBillsHttpErrors() =
        runTest {
            val mockEngine =
                MockEngine { request ->
                    val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    when (request.url.encodedPath) {
                        "/investments" -> respond("""{"message":"boom"}""", HttpStatusCode.InternalServerError, jsonHeaders)
                        "/bills" -> respond("""{"message":"upstream down"}""", HttpStatusCode.BadGateway, jsonHeaders)
                        else -> respond("""{"message":"not found"}""", HttpStatusCode.NotFound, jsonHeaders)
                    }
                }
            val client = PluggyOpenFinanceClient(httpClient = HttpClient(mockEngine))
            assertFailsWith<OpenFinanceProviderException> {
                client.fetchInvestments("key", OpenFinanceItemInfo("item-1", "Nubank", "UPDATED"))
            }
            assertFailsWith<OpenFinanceProviderException> {
                client.fetchCreditBills(
                    "key",
                    OpenFinanceAccount("acc-1", "item-1", "Nubank", "Card", type = OpenFinanceAccountType.CREDIT),
                )
            }
        }

    @Test
    fun staleReservesArePrunedOnlyWhenFetchSucceedsAndManualReservesStay() =
        runTest {
            val nowInstant = Instant.parse("2026-12-10T12:00:00Z")
            val savings = TestSavingsRepository()
            savings.upsertReserve(
                SavingsReserve(
                    id = "res-manual",
                    name = "Reserva Manual",
                    kind = ReserveKind.PIGGY_BANK,
                    source = ReserveSource.MANUAL,
                    balanceCents = 50_000L,
                    institutionName = null,
                    externalId = null,
                    updatedAt = nowInstant,
                    active = true,
                ),
            )
            val settings = TestSettingsRepository()
            val secretStore = TestSecretStore()
            val ofRepo = TestOpenFinanceRepository()
            val categories = TestCategoryRepository(listOf(Category("cat-other", "Outros", CategoryType.VARIABLE)))
            val cards = TestCreditCardRepository()
            val expenses = TestExpenseRepository()
            val incomes = TestIncomeRepository()
            var failInvItem1 = false
            var item1Investments =
                listOf(
                    OpenFinanceInvestment("inv-a", "item-1", "Nubank", "CDB A", "FIXED_INCOME", balanceCents = 100_000L),
                    OpenFinanceInvestment("inv-b", "item-1", "Nubank", "CDB B", "FIXED_INCOME", balanceCents = 200_000L),
                )
            var item1SavingsBalance = 30_000L

            val provider =
                object : OpenFinanceProvider {
                    override val id = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ) = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ) = OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(
                        OpenFinanceAccount(
                            id = "sav-1",
                            itemId = item.itemId,
                            institutionName = "Nubank",
                            name = "Poupança",
                            type = OpenFinanceAccountType.BANK,
                            subtype = "SAVINGS_ACCOUNT",
                            balanceCents = item1SavingsBalance,
                        ),
                    )

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = emptyList<OpenFinanceTransaction>()

                    override suspend fun fetchInvestments(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ): List<OpenFinanceInvestment> {
                        if (failInvItem1) {
                            throw OpenFinanceProviderException(OpenFinanceErrorCode.API_ERROR, "HTTP 500")
                        }
                        return item1Investments
                    }
                }

            var nextId = 1
            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = expenses,
                    incomeRepository = incomes,
                    savingsRepository = savings,
                    now = { nowInstant },
                    idFactory = { "${it}_${nextId++}" },
                )
            assertTrue(service.saveConfigAndDiscoverAccounts("cid", "csec", listOf("item-1"), true, false))
            assertTrue(service.syncNow())
            assertEquals(4, savings.listReserves().size) // manual + inv-a + inv-b + sav-1

            // When /investments FAILS, existing investment reserves must NOT be wiped!
            failInvItem1 = true
            assertTrue(service.syncNow())
            assertNotNull(savings.findReserveByExternalId("pluggy:inv:inv-a"))
            assertNotNull(savings.findReserveByExternalId("pluggy:inv:inv-b"))
            assertNotNull(savings.findReserveByExternalId("pluggy:sav:sav-1"))
            assertNotNull(savings.listReserves().firstOrNull { it.id == "res-manual" })

            // When /investments SUCCEEDS without inv-b and inv-a balance <= 0, and savings <= 0: prune stale!
            failInvItem1 = false
            item1Investments =
                listOf(
                    OpenFinanceInvestment("inv-a", "item-1", "Nubank", "CDB A", "FIXED_INCOME", balanceCents = 0L),
                )
            item1SavingsBalance = 0L
            assertTrue(service.syncNow())
            assertNull(savings.findReserveByExternalId("pluggy:inv:inv-a"))
            assertNull(savings.findReserveByExternalId("pluggy:inv:inv-b"))
            assertNull(savings.findReserveByExternalId("pluggy:sav:sav-1"))
            assertNotNull(savings.listReserves().firstOrNull { it.id == "res-manual" })
        }

    @Test
    fun partialItemAndBillFetchFailuresPreserveCachedItemsAccountsAndBills() =
        runTest {
            val nowInstant = Instant.parse("2026-12-10T12:00:00Z")
            val settings = TestSettingsRepository()
            val secretStore = TestSecretStore()
            val ofRepo = TestOpenFinanceRepository()
            val categories = TestCategoryRepository(listOf(Category("cat-other", "Outros", CategoryType.VARIABLE)))
            val cards = TestCreditCardRepository()
            val expenses = TestExpenseRepository()
            val incomes = TestIncomeRepository()
            var failItem2 = false
            var failBillItem1 = false

            val provider =
                object : OpenFinanceProvider {
                    override val id = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ) = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ): OpenFinanceItemInfo {
                        if (itemId == "item-2" && failItem2) {
                            throw OpenFinanceProviderException(OpenFinanceErrorCode.API_ERROR, "HTTP 503")
                        }
                        return OpenFinanceItemInfo(itemId, if (itemId == "item-1") "Nubank" else "Itaú", "UPDATED")
                    }

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(
                        OpenFinanceAccount(
                            id = "acc-${item.itemId}",
                            itemId = item.itemId,
                            institutionName = item.institutionName,
                            name = "Card ${item.itemId}",
                            type = OpenFinanceAccountType.CREDIT,
                        ),
                    )

                    override suspend fun fetchCreditBills(
                        apiKey: String,
                        account: OpenFinanceAccount,
                    ): List<OpenFinanceCreditBill> {
                        if (account.id == "acc-item-1" && failBillItem1) {
                            throw OpenFinanceProviderException(OpenFinanceErrorCode.API_ERROR, "HTTP 502")
                        }
                        return listOf(
                            OpenFinanceCreditBill(
                                id = "bill-${account.id}",
                                accountId = account.id,
                                dueDate = LocalDate(2026, 12, 5),
                                closingDate = LocalDate(2026, 11, 28),
                                totalAmountCents = 150_000L,
                            ),
                        )
                    }

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = emptyList<OpenFinanceTransaction>()
                }

            var nextId = 1
            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = expenses,
                    incomeRepository = incomes,
                    now = { nowInstant },
                    idFactory = { "${it}_${nextId++}" },
                )
            assertTrue(service.saveConfigAndDiscoverAccounts("cid", "csec", listOf("item-1", "item-2"), true, false))
            assertTrue(service.syncNow())
            assertEquals(2, service.state.value.items.size)
            assertEquals(2, service.state.value.accounts.size)
            assertEquals(2, service.state.value.creditBills.size)

            // Item-2 fetch fails AND item-1 bills fetch fails -> both cached records must survive!
            failItem2 = true
            failBillItem1 = true
            assertTrue(service.syncNow())
            assertEquals(setOf("item-1", "item-2"), service.state.value.items.map { it.itemId }.toSet())
            assertEquals(setOf("acc-item-1", "acc-item-2"), service.state.value.accounts.map { it.id }.toSet())
            assertEquals(
                setOf("bill-acc-item-1", "bill-acc-item-2"),
                service.state.value.creditBills.map { it.id }.toSet(),
            )
        }

    @Test
    fun routineResyncPreservesUserManualEditsOnSyncedExpense() =
        runTest {
            val nowInstant = Instant.parse("2026-12-10T12:00:00Z")
            val settings = TestSettingsRepository()
            val secretStore = TestSecretStore()
            val ofRepo = TestOpenFinanceRepository()
            val categories =
                TestCategoryRepository(
                    listOf(
                        Category("cat-outros", "Outros", CategoryType.VARIABLE),
                        Category("cat-lazer", "Lazer", CategoryType.VARIABLE),
                        Category("cat-mercado", "Mercado", CategoryType.VARIABLE),
                    ),
                )
            val cards =
                TestCreditCardRepository(
                    listOf(
                        CreditCard("card-nu", "Nubank", 25, 5, true),
                        CreditCard("card-manual", "Manual", 20, 1, true),
                    ),
                )
            val expenses = TestExpenseRepository()
            val incomes = TestIncomeRepository()
            val provider =
                object : OpenFinanceProvider {
                    override val id = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ) = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ) = OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(
                        OpenFinanceAccount(
                            id = "acc-card",
                            itemId = item.itemId,
                            institutionName = "Nubank",
                            name = "Nubank",
                            type = OpenFinanceAccountType.CREDIT,
                            creditClosingDay = 25,
                            creditDueDay = 5,
                        ),
                    )

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = listOf(
                        OpenFinanceTransaction(
                            externalId = "tx-manual-edit",
                            accountId = account.id,
                            itemId = account.itemId,
                            institutionName = "Nubank",
                            accountType = OpenFinanceAccountType.CREDIT,
                            date = LocalDate(2026, 12, 5),
                            description = "Supermercado X",
                            descriptionRaw = "SUPERMERCADO X LTDA",
                            amountCents = 12_000L,
                            direction = OpenFinanceDirection.DEBIT,
                            providerCategory = "Groceries",
                        ),
                    )
                }

            var nextId = 1
            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = expenses,
                    incomeRepository = incomes,
                    now = { nowInstant },
                    idFactory = { "${it}_${nextId++}" },
                )
            assertTrue(service.saveConfigAndDiscoverAccounts("cid", "csec", listOf("item-1"), true, false))
            assertTrue(service.syncNow())

            // Simulate user manually editing note, categoryId, and creditCardId
            val imported = expenses.stored.single()
            expenses.upsert(
                imported.copy(
                    note = "Churrasco com amigos",
                    merchant = "Churrasco com amigos",
                    categoryId = "cat-lazer",
                    creditCardId = "card-manual",
                ),
            )

            // Routine re-sync MUST preserve manual edits!
            assertTrue(service.syncNow())
            val after = expenses.stored.single()
            assertEquals("Churrasco com amigos", after.note)
            assertEquals("cat-lazer", after.categoryId)
            assertEquals("card-manual", after.creditCardId)
        }

    @Test
    fun deletingIneligiblePendingExpenseCleansImportedMarkerSoPostedTxCanReimport() =
        runTest {
            val nowInstant = Instant.parse("2026-12-01T12:00:00Z")
            val settings = TestSettingsRepository()
            val secretStore = TestSecretStore()
            val ofRepo = TestOpenFinanceRepository()
            val categories = TestCategoryRepository(listOf(Category("cat-other", "Outros", CategoryType.VARIABLE)))
            val cards = TestCreditCardRepository()
            val expenses = TestExpenseRepository()
            val incomes = TestIncomeRepository()
            var txStatus = "PENDING"
            var txDate = LocalDate(2026, 12, 20) // future bank debit -> ineligible

            val provider =
                object : OpenFinanceProvider {
                    override val id = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ) = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ) = OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(OpenFinanceAccount("acc-bank", item.itemId, "Nubank", "Conta", type = OpenFinanceAccountType.BANK))

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = listOf(
                        OpenFinanceTransaction(
                            externalId = "tx-pending-then-posted",
                            accountId = account.id,
                            itemId = account.itemId,
                            institutionName = "Nubank",
                            accountType = OpenFinanceAccountType.BANK,
                            date = txDate,
                            description = "Boleto Energia",
                            amountCents = 21_000L,
                            direction = OpenFinanceDirection.DEBIT,
                            status = txStatus,
                        ),
                    )
                }

            // Seed a stale expense + imported marker for the currently ineligible tx
            expenses.upsert(
                Expense(
                    id = "exp-stale",
                    occurredAt = LocalDate(2026, 12, 20),
                    amountCents = 21_000L,
                    categoryId = "cat-other",
                    note = "Boleto Energia",
                    paymentMethod = PaymentMethod.TRANSFER,
                    createdAt = nowInstant,
                ),
            )
            ofRepo.recordImportedTransaction(
                "tx-pending-then-posted",
                OpenFinanceProviderId.PLUGGY,
                "acc-bank",
                "EXPENSE",
                "exp-stale",
                nowInstant,
            )

            var nextId = 1
            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = expenses,
                    incomeRepository = incomes,
                    now = { nowInstant },
                    idFactory = { "${it}_${nextId++}" },
                )
            assertTrue(service.saveConfigAndDiscoverAccounts("cid", "csec", listOf("item-1"), true, false))

            // First sync deletes exp-stale AND its open_finance_imported_tx marker
            assertTrue(service.syncNow())
            assertTrue(expenses.stored.isEmpty())
            assertFalse("tx-pending-then-posted" in ofRepo.listImportedExternalIds(OpenFinanceProviderId.PLUGGY))

            // Later when the tx posts and becomes eligible, it MUST re-import cleanly!
            txStatus = "POSTED"
            txDate = LocalDate(2026, 12, 1)
            assertTrue(service.syncNow())
            assertEquals(1, expenses.stored.size)
            assertTrue("tx-pending-then-posted" in ofRepo.listImportedExternalIds(OpenFinanceProviderId.PLUGGY))
        }

    @Test
    fun claimMatchingScheduleItemUsesCustomFinancialCycleBoundaries() {
        val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.CUSTOM_DAY, customDay = 25)
        // For customDay = 25, cycle 2026-12 runs from 2026-11-25 through 2026-12-24
        val txDate = LocalDate(2026, 12, 2)
        assertEquals(YearMonth(2026, 12), FinancialCycle.cycleMonthForDate(txDate, cycleConfig))
        val scheduleInSameCycle =
            PaymentScheduleItem(
                id = "sched-nov28",
                kind = ScheduleKind.SUBSCRIPTION,
                refId = "sub-net",
                categoryId = "cat-home",
                // Calendar Nov, but financial cycle 2026-12!
                dueDate = LocalDate(2026, 11, 28),
                amountCents = 11_990L,
                status = ScheduleStatus.DUE,
                paidAt = null,
            )
        val accounts =
            mapOf(
                "acc-bank" to OpenFinanceAccount("acc-bank", "item-1", "Nubank", "Conta", type = OpenFinanceAccountType.BANK),
            )
        val tx =
            OpenFinanceTransaction(
                externalId = "tx-net",
                accountId = "acc-bank",
                itemId = "item-1",
                institutionName = "Nubank",
                accountType = OpenFinanceAccountType.BANK,
                date = txDate,
                description = "Internet Fibra",
                amountCents = 11_990L,
                direction = OpenFinanceDirection.DEBIT,
            )
        val items =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = listOf(tx),
                accountsById = accounts,
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = emptyList(),
                existingIncomes = emptyList(),
                categories = listOf(Category("cat-home", "Moradia", CategoryType.FIXED)),
                hasConnectedCreditCard = false,
                dueScheduleItems = listOf(scheduleInSameCycle),
                commitmentNamesByRefId = mapOf("sub-net" to "Internet Fibra"),
                today = LocalDate(2026, 12, 5),
                cycleConfig = cycleConfig,
            )
        assertEquals("sched-nov28", items.single().matchedScheduleItemId)
    }

    @Test
    fun pluggyClientConvertsMeaningfulUtcTimestampToLocalDateButKeepsMidnightDateOnly() =
        runTest {
            val mockEngine =
                MockEngine { _ ->
                    val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    respond(
                        """
                        {
                          "results": [
                            {
                              "id": "tx-late-utc",
                              "accountId": "acc-1",
                              "date": "2026-12-02T01:30:00.000Z",
                              "description": "Jantar",
                              "amount": 80.00,
                              "type": "DEBIT",
                              "status": "POSTED",
                              "creditCardMetadata": {
                                "purchaseDate": "2026-12-02T02:00:00.000Z"
                              }
                            },
                            {
                              "id": "tx-midnight-utc",
                              "accountId": "acc-1",
                              "date": "2026-12-02T00:00:00.000Z",
                              "description": "Date Only",
                              "amount": 50.00,
                              "type": "DEBIT",
                              "status": "POSTED",
                              "creditCardMetadata": {
                                "purchaseDate": "2026-12-02T00:00:00Z"
                              }
                            }
                          ],
                          "next": null
                        }
                        """.trimIndent(),
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }
            val saoPaulo = TimeZone.of("America/Sao_Paulo")
            val client = PluggyOpenFinanceClient(httpClient = HttpClient(mockEngine), timeZone = saoPaulo)
            val acc = OpenFinanceAccount("acc-1", "item-1", "Nubank", "Card", type = OpenFinanceAccountType.CREDIT)
            val txs = client.fetchTransactions("key", acc, LocalDate(2026, 11, 1), LocalDate(2026, 12, 31))
            val byId = txs.associateBy { it.externalId }
            // 2026-12-02T01:30:00Z in America/Sao_Paulo (UTC-3) is 2026-12-01 22:30
            assertEquals(LocalDate(2026, 12, 1), byId["tx-late-utc"]!!.date)
            assertEquals(LocalDate(2026, 12, 1), byId["tx-late-utc"]!!.purchaseDate)
            // Midnight UTC date-only timestamps must stay 2026-12-02
            assertEquals(LocalDate(2026, 12, 2), byId["tx-midnight-utc"]!!.date)
            assertEquals(LocalDate(2026, 12, 2), byId["tx-midnight-utc"]!!.purchaseDate)
        }

    @Test
    fun heuristicDuplicateRequiresDescriptionOverlapForSameAmountTransactions() {
        val accounts =
            mapOf(
                "acc-bank" to OpenFinanceAccount("acc-bank", "item-1", "Nubank", "Conta", type = OpenFinanceAccountType.BANK),
            )
        val categories = listOf(Category("cat-other", "Outros", CategoryType.VARIABLE))
        val existingExpenses =
            listOf(
                Expense(
                    id = "exp-uber",
                    occurredAt = LocalDate(2026, 12, 1),
                    amountCents = 2_500L,
                    categoryId = "cat-other",
                    note = "Uber Centro",
                    merchant = "Uber Centro",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-12-01T12:00:00Z"),
                ),
            )
        val existingIncomes =
            listOf(
                IncomeEntry(
                    id = "inc-joao",
                    receivedAt = LocalDate(2026, 12, 1),
                    amountCents = 10_000L,
                    description = "Pix recebido Joao",
                    kind = IncomeKind.INCOME,
                    createdAt = Instant.parse("2026-12-01T12:00:00Z"),
                ),
            )
        val txs =
            listOf(
                OpenFinanceTransaction(
                    externalId = "tx-cafe",
                    accountId = "acc-bank",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 1),
                    description = "Padaria Primavera",
                    amountCents = 2_500L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                OpenFinanceTransaction(
                    externalId = "tx-uber-dup",
                    accountId = "acc-bank",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 1),
                    description = "Uber Viagem",
                    amountCents = 2_500L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                OpenFinanceTransaction(
                    externalId = "tx-maria",
                    accountId = "acc-bank",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 2),
                    description = "Pix recebido Maria",
                    amountCents = 10_000L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
                OpenFinanceTransaction(
                    externalId = "tx-joao-dup",
                    accountId = "acc-bank",
                    itemId = "item-1",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 2),
                    description = "Pix recebido Joao",
                    amountCents = 10_000L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
            )

        val review =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = txs,
                accountsById = accounts,
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = existingExpenses,
                existingIncomes = existingIncomes,
                categories = categories,
                hasConnectedCreditCard = false,
                today = LocalDate(2026, 12, 5),
            ).associateBy { it.transaction.externalId }

        assertFalse(review["tx-cafe"]!!.isPossibleDuplicate)
        assertTrue(review["tx-uber-dup"]!!.isPossibleDuplicate)
        assertFalse(review["tx-maria"]!!.isPossibleDuplicate)
        assertTrue(review["tx-joao-dup"]!!.isPossibleDuplicate)
    }

    @Test
    fun autoTrackEssentialNonCardBillsIncludesPersistedExpensesDuringIncrementalSync() =
        runTest {
            val nowInstant = Instant.parse("2026-12-10T12:00:00Z")
            val settings = TestSettingsRepository()
            settings.setString(StoreSavingsActions.KEY_CYCLE_MODE, BudgetCycleMode.CALENDAR_MONTH.id)
            val secretStore = TestSecretStore()
            val ofRepo = TestOpenFinanceRepository()
            val categories =
                TestCategoryRepository(
                    listOf(
                        Category("cat-home", "Moradia", CategoryType.FIXED),
                        Category("cat-other", "Outros", CategoryType.VARIABLE),
                    ),
                )
            val cards = TestCreditCardRepository()
            val expenses = TestExpenseRepository()
            val incomes = TestIncomeRepository()
            val subs = TestSubscriptionRepository()
            val schedules = TestScheduleRepository()

            // Seed previous month's bill already persisted in expenseRepository
            expenses.upsert(
                Expense(
                    id = "exp-eq-nov",
                    occurredAt = LocalDate(2026, 11, 10),
                    amountCents = 31_000L,
                    categoryId = "cat-home",
                    note = "Equatorial Energia",
                    merchant = "Equatorial Energia",
                    paymentMethod = PaymentMethod.PIX,
                    createdAt = Instant.parse("2026-11-10T12:00:00Z"),
                ),
            )

            // Incremental sync only returns December's transaction
            val provider =
                object : OpenFinanceProvider {
                    override val id = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ) = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ) = OpenFinanceItemInfo(itemId, "Itaú", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(OpenFinanceAccount("acc-bank", item.itemId, "Itaú", "Conta", type = OpenFinanceAccountType.BANK))

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = listOf(
                        OpenFinanceTransaction(
                            externalId = "tx-eq-dec",
                            accountId = account.id,
                            itemId = account.itemId,
                            institutionName = "Itaú",
                            accountType = OpenFinanceAccountType.BANK,
                            date = LocalDate(2026, 12, 10),
                            description = "Equatorial Energia",
                            providerCategory = "Electricity",
                            amountCents = 32_500L,
                            direction = OpenFinanceDirection.DEBIT,
                        ),
                    )
                }

            var nextId = 1
            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = expenses,
                    incomeRepository = incomes,
                    scheduleRepository = schedules,
                    subscriptionRepository = subs,
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subs, schedules),
                    now = { nowInstant },
                    idFactory = { "${it}_${nextId++}" },
                )
            assertTrue(service.saveConfigAndDiscoverAccounts("cid", "csec", listOf("item-1"), true, false))
            assertTrue(service.syncNow())
            assertEquals(1, subs.listActive().size)
            assertTrue(subs.listActive().single().name.contains("Equatorial", ignoreCase = true))
        }

    @Test
    fun creditTransactionsCheckMPlus2InMonthsToCheckAndImportSelectedUsesCycleConfig() =
        runTest {
            val nowInstant = Instant.parse("2026-12-01T12:00:00Z")
            val settings = TestSettingsRepository()
            settings.setString(StoreSavingsActions.KEY_CYCLE_MODE, BudgetCycleMode.CUSTOM_DAY.id)
            settings.setString(StoreSavingsActions.KEY_CYCLE_CUSTOM_DAY, "25")
            val secretStore = TestSecretStore()
            val ofRepo = TestOpenFinanceRepository()
            val categories = TestCategoryRepository(listOf(Category("cat-other", "Outros", CategoryType.VARIABLE)))
            val cards = TestCreditCardRepository(listOf(CreditCard("card-nu", "Nubank", 25, 5, true)))
            val expenses = TestExpenseRepository()
            val incomes = TestIncomeRepository()
            val queriedMonths = mutableSetOf<YearMonth>()
            val trackingExpenses =
                object : TestExpenseRepository() {
                    override suspend fun byMonth(yearMonth: YearMonth): List<Expense> {
                        queriedMonths += yearMonth
                        return super.byMonth(yearMonth)
                    }
                }
            val provider =
                object : OpenFinanceProvider {
                    override val id = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ) = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ) = OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(
                        OpenFinanceAccount(
                            id = "acc-card",
                            itemId = item.itemId,
                            institutionName = "Nubank",
                            name = "Nubank",
                            type = OpenFinanceAccountType.CREDIT,
                            creditClosingDay = 25,
                            creditDueDay = 5,
                        ),
                    )

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = listOf(
                        OpenFinanceTransaction(
                            externalId = "tx-post-close",
                            accountId = account.id,
                            itemId = account.itemId,
                            institutionName = "Nubank",
                            accountType = OpenFinanceAccountType.CREDIT,
                            date = LocalDate(2026, 11, 28),
                            description = "Compra Pos Fechamento",
                            amountCents = 19_900L,
                            direction = OpenFinanceDirection.DEBIT,
                            installmentNumber = 1,
                            totalInstallments = 3,
                        ),
                    )
                }

            var nextId = 1
            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = trackingExpenses,
                    incomeRepository = incomes,
                    now = { nowInstant },
                    idFactory = { "${it}_${nextId++}" },
                )
            assertTrue(service.saveConfigAndDiscoverAccounts("cid", "csec", listOf("item-1"), false, false))
            assertTrue(service.syncNow())
            // M+2 relative to 2026-11 is 2027-01
            assertTrue(YearMonth(2027, 1) in queriedMonths)

            // importSelectedReviewItems respects custom cycle config when recording metadata
            assertTrue(service.importSelectedReviewItems())
            assertEquals(1, trackingExpenses.stored.size)
            assertEquals(1, ofRepo.listAllEntityMetadata().size)
        }
}

private class TestSecretStore : AdvisorSecretStore {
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

private class TestSettingsRepository : SettingsRepository {
    private val map = mutableMapOf<String, String>()

    override suspend fun getString(key: String): String? = map[key]

    override suspend fun setString(
        key: String,
        value: String,
    ) {
        map[key] = value
    }
}

private class TestOpenFinanceRepository : OpenFinanceRepository {
    private val records = linkedMapOf<String, OpenFinanceImportedRecord>()
    private val metadata = linkedMapOf<String, OpenFinanceEntityMetadata>()

    override suspend fun listImportedExternalIds(provider: OpenFinanceProviderId): Set<String> = records.keys.toSet()

    override suspend fun listImportedTargetsByProvider(provider: OpenFinanceProviderId): Map<String, Pair<String, String>> =
        records.values.associate { it.externalId to (it.targetKind to it.targetId) }

    override suspend fun listImportedRecordsByProvider(provider: OpenFinanceProviderId): List<OpenFinanceImportedRecord> =
        records.values.toList()

    override suspend fun deleteImportedTransaction(externalId: String) {
        records.remove(externalId)
    }

    override suspend fun deleteImportedTransactionByTarget(
        targetKind: String,
        targetId: String,
    ) {
        val keys = records.values.filter { it.targetKind == targetKind && it.targetId == targetId }.map { it.externalId }
        keys.forEach { records.remove(it) }
    }

    override suspend fun recordImportedTransaction(
        externalId: String,
        provider: OpenFinanceProviderId,
        accountId: String,
        targetKind: String,
        targetId: String,
        importedAt: Instant,
    ) {
        records[externalId] = OpenFinanceImportedRecord(externalId, accountId, targetKind, targetId)
    }

    override suspend fun upsertEntityMetadata(metadata: OpenFinanceEntityMetadata) {
        this.metadata["${metadata.entityKind.name}:${metadata.entityId}"] = metadata
    }

    override suspend fun listAllEntityMetadata(): List<OpenFinanceEntityMetadata> = metadata.values.toList()

    override suspend fun findEntityMetadata(
        kind: OpenFinanceEntityKind,
        entityId: String,
    ): OpenFinanceEntityMetadata? = metadata["${kind.name}:$entityId"]
}

private class TestSavingsRepository : SavingsRepository {
    private val reserves = mutableListOf<SavingsReserve>()
    private val goals = mutableListOf<SavingsGoal>()

    override suspend fun listReserves(): List<SavingsReserve> = reserves.toList()

    override suspend fun upsertReserve(reserve: SavingsReserve) {
        reserves.removeAll { it.id == reserve.id }
        reserves += reserve
    }

    override suspend fun deleteReserve(id: String) {
        reserves.removeAll { it.id == id }
    }

    override suspend fun findReserveByExternalId(externalId: String): SavingsReserve? = reserves.firstOrNull { it.externalId == externalId }

    override suspend fun listGoals(): List<SavingsGoal> = goals.toList()

    override suspend fun upsertGoal(goal: SavingsGoal) {
        goals.removeAll { it.id == goal.id }
        goals += goal
    }

    override suspend fun deleteGoal(id: String) {
        goals.removeAll { it.id == id }
    }
}

private class TestCategoryRepository(
    private val items: List<Category>,
) : CategoryRepository {
    override suspend fun list(): List<Category> = items

    override suspend fun upsert(category: Category) = Unit

    override suspend fun delete(id: String) = Unit

    override suspend fun usageCount(id: String): Long = 0L
}

private class TestCreditCardRepository(
    initial: List<CreditCard> = emptyList(),
) : CreditCardRepository {
    private val cards = initial.toMutableList()

    override suspend fun list(): List<CreditCard> = cards.toList()

    override suspend fun listActive(): List<CreditCard> = cards.filter { it.active }

    override suspend fun upsert(card: CreditCard) {
        cards.removeAll { it.id == card.id }
        cards += card
    }

    override suspend fun deactivate(id: String) {
        val idx = cards.indexOfFirst { it.id == id }
        if (idx >= 0) cards[idx] = cards[idx].copy(active = false)
    }
}

private class TestSubscriptionRepository : SubscriptionRepository {
    private val items = mutableListOf<Subscription>()

    override suspend fun upsert(subscription: Subscription) {
        items.removeAll { it.id == subscription.id }
        items += subscription
    }

    override suspend fun deactivate(id: String) {
        val idx = items.indexOfFirst { it.id == id }
        if (idx >= 0) items[idx] = items[idx].copy(active = false)
    }

    override suspend fun list(): List<Subscription> = items.toList()

    override suspend fun listActive(): List<Subscription> = items.filter { it.active }
}

private class TestScheduleRepository : ScheduleRepository {
    private val items = mutableListOf<PaymentScheduleItem>()

    override suspend fun upsert(item: PaymentScheduleItem) {
        items.removeAll { it.id == item.id }
        items += item
    }

    override suspend fun findById(id: String): PaymentScheduleItem? = items.firstOrNull { it.id == id }

    override suspend fun findByRefAndDate(
        refId: String,
        dueDate: LocalDate,
    ): PaymentScheduleItem? = items.firstOrNull { it.refId == refId && it.dueDate == dueDate }

    override suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<PaymentScheduleItem> = items.filter { it.dueDate >= from && it.dueDate <= to }

    override suspend fun commitmentsForMonth(yearMonth: YearMonth): Long =
        items
            .filter { YearMonth.fromDate(it.dueDate) == yearMonth && it.status == ScheduleStatus.DUE }
            .sumOf { it.amountCents }

    override suspend fun markStatus(
        id: String,
        status: ScheduleStatus,
        paidAtIso: String?,
    ) {
        val idx = items.indexOfFirst { it.id == id }
        if (idx >= 0) {
            items[idx] =
                items[idx].copy(
                    status = status,
                    paidAt = paidAtIso?.let { runCatching { Instant.parse(it) }.getOrNull() },
                )
        }
    }

    override suspend fun deleteByRefAndKindFromDate(
        refId: String,
        kind: ScheduleKind,
        fromDateInclusive: LocalDate,
    ) {
        items.removeAll { it.refId == refId && it.kind == kind && it.dueDate >= fromDateInclusive }
    }
}

private open class TestExpenseRepository : ExpenseRepository {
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

    override suspend fun byDateRange(
        from: LocalDate,
        to: LocalDate,
    ): List<Expense> = stored.filter { it.occurredAt >= from && it.occurredAt <= to }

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

private class TestIncomeRepository : IncomeRepository {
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
