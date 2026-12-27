package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.data.openfinance.DefaultOpenFinanceSyncService
import com.samluiz.gyst.data.openfinance.PluggyOpenFinanceClient
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.PlannedExpenseRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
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
    fun filtersPendingDetectsInternalTransfersAndReconcilesDueCommitments() {
        val categories =
            listOf(
                Category("cat-subs", "Assinaturas", CategoryType.FIXED),
                Category("cat-other", "Outros", CategoryType.VARIABLE),
            )
        val accounts =
            mapOf(
                "acc-caixa" to OpenFinanceAccount("acc-caixa", "item-c", "Caixa", "Conta Caixa", type = OpenFinanceAccountType.BANK),
                "acc-nu" to OpenFinanceAccount("acc-nu", "item-n", "Nubank", "Conta Nubank", type = OpenFinanceAccountType.BANK),
                "acc-nu-card" to OpenFinanceAccount("acc-nu-card", "item-n", "Nubank", "Cartão", type = OpenFinanceAccountType.CREDIT),
            )
        val dueSchedule =
            PaymentScheduleItem(
                id = "sched-yt-1",
                kind = ScheduleKind.SUBSCRIPTION,
                refId = "sub-yt",
                categoryId = "cat-subs",
                dueDate = LocalDate(2026, 12, 2),
                amountCents = 5_390L,
                status = ScheduleStatus.DUE,
                paidAt = null,
            )
        val txs =
            listOf(
                // PENDING transaction -> completely omitted
                OpenFinanceTransaction(
                    externalId = "tx-pending",
                    accountId = "acc-nu-card",
                    itemId = "item-n",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 12, 1),
                    description = "Uber Pending",
                    amountCents = 2_500L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "PENDING",
                ),
                // Internal transfer Caixa -> Nubank (R$ 1000.00 within 1 day)
                OpenFinanceTransaction(
                    externalId = "tx-xfer-out",
                    accountId = "acc-caixa",
                    itemId = "item-c",
                    institutionName = "Caixa",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 1),
                    description = "Pix enviado Samuel",
                    amountCents = 100_000L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                OpenFinanceTransaction(
                    externalId = "tx-xfer-in",
                    accountId = "acc-nu",
                    itemId = "item-n",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 1),
                    description = "Pix recebido Samuel",
                    amountCents = 100_000L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
                // Real credit card charge matching YouTube Premium subscription DUE item
                OpenFinanceTransaction(
                    externalId = "tx-yt",
                    accountId = "acc-nu-card",
                    itemId = "item-n",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 12, 2),
                    description = "Google YouTube Premium",
                    amountCents = 5_390L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
            )

        val review =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = txs,
                accountsById = accounts,
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = emptyList(),
                existingIncomes = emptyList(),
                categories = categories,
                hasConnectedCreditCard = true,
                dueScheduleItems = listOf(dueSchedule),
                commitmentNamesByRefId = mapOf("sub-yt" to "YouTube Premium"),
            )

        assertEquals(3, review.size) // pending excluded
        val byId = review.associateBy { it.transaction.externalId }
        assertTrue(byId["tx-xfer-out"]!!.isInternalTransfer)
        assertFalse(byId["tx-xfer-out"]!!.selected)
        assertTrue(byId["tx-xfer-in"]!!.isInternalTransfer)
        assertFalse(byId["tx-xfer-in"]!!.selected)

        val yt = byId["tx-yt"]!!
        assertTrue(yt.selected)
        assertEquals("sched-yt-1", yt.matchedScheduleItemId)
        assertEquals("cat-subs", yt.categoryId)
    }

    @Test
    fun pluggyClientParsesAuthItemAccountsAndV2CursorTransactions() =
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
                        "/v2/transactions" -> {
                            val after = request.url.parameters["after"]
                            if (after == null) {
                                respond(
                                    """
                                    {
                                      "results": [
                                        {
                                          "id": "tx-1",
                                          "accountId": "acc-1",
                                          "date": "2026-12-01T10:00:00.000Z",
                                          "description": "Padaria Central",
                                          "amount": 18.5,
                                          "type": "DEBIT",
                                          "status": "POSTED",
                                          "category": "Eating out",
                                          "creditCardMetadata": {"installmentNumber": 1, "totalInstallments": 2}
                                        }
                                      ],
                                      "next": "?accountId=acc-1&after=cursor-page-2"
                                    }
                                    """.trimIndent(),
                                    HttpStatusCode.OK,
                                    jsonHeaders,
                                )
                            } else {
                                respond(
                                    """
                                    {
                                      "results": [
                                        {
                                          "id": "tx-2",
                                          "accountId": "acc-1",
                                          "date": "2026-11-30T10:00:00.000Z",
                                          "description": "Mercado Central",
                                          "amount": 99.90,
                                          "type": "DEBIT",
                                          "status": "POSTED"
                                        }
                                      ],
                                      "next": null
                                    }
                                    """.trimIndent(),
                                    HttpStatusCode.OK,
                                    jsonHeaders,
                                )
                            }
                        }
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
            assertEquals(2, txs.size)
            assertEquals(1_850L, txs[0].amountCents)
            assertEquals(OpenFinanceDirection.DEBIT, txs[0].direction)
            assertEquals(1, txs[0].installmentNumber)
            assertEquals(2, txs[0].totalInstallments)
            assertEquals(9_990L, txs[1].amountCents)
        }

    @Test
    fun pluggyClientParsesRichTransactionAndInvestmentMetadata() =
        runTest {
            val mockEngine =
                MockEngine { request ->
                    val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    when (request.url.encodedPath) {
                        "/v2/transactions" ->
                            respond(
                                """
                                {
                                  "results": [
                                    {
                                      "id": "tx-rich-1",
                                      "accountId": "acc-1",
                                      "date": "2026-12-01T10:00:00.000Z",
                                      "description": "Compra no débito|PAGUE MENOS",
                                      "descriptionRaw": "Compra no débito|PAGUE MENOS FILIAL 42",
                                      "operationType": "CARTAO_DEBITO",
                                      "amount": 49.90,
                                      "type": "DEBIT",
                                      "status": "POSTED",
                                      "category": "Healthcare",
                                      "merchant": {
                                        "name": "Pague Menos",
                                        "businessName": "Empreendimentos Pague Menos S/A",
                                        "cnpj": "06626253000151",
                                        "cnae": "4771701"
                                      },
                                      "paymentData": {
                                        "receiver": {
                                          "name": "Pague Menos SA",
                                          "documentNumber": {"value": "06.626.253/0001-51"},
                                          "routingNumber": "341"
                                        }
                                      },
                                      "creditCardMetadata": {
                                        "installmentNumber": 2,
                                        "totalInstallments": 4,
                                        "totalAmount": 199.60,
                                        "cardNumber": "4821",
                                        "purchaseDate": "2026-11-01T12:00:00.000Z",
                                        "billId": "bill-dec",
                                        "payeeMCC": 5912,
                                        "billForecastDate": "2026-12",
                                        "transactionDateTime": "2026-11-01T12:00:00.000Z",
                                        "paymentType": "INSTALLMENT",
                                        "feeType": "OTHER"
                                      }
                                    }
                                  ],
                                  "next": null
                                }
                                """.trimIndent(),
                                HttpStatusCode.OK,
                                jsonHeaders,
                            )
                        "/investments" ->
                            respond(
                                """
                                {
                                  "results": [
                                    {
                                      "id": "inv-1",
                                      "itemId": "item-1",
                                      "name": "CDB Liquidez Diária",
                                      "type": "FIXED_INCOME",
                                      "subtype": "CDB",
                                      "balance": 15250.40,
                                      "amount": 15000.00,
                                      "amountProfit": 250.40,
                                      "taxes": 37.56,
                                      "code": "CDB123",
                                      "isin": "BRCDB00001",
                                      "issuer": "Banco Inter",
                                      "rate": 102,
                                      "rateType": "CDI",
                                      "dueDate": "2028-06-15T00:00:00.000Z"
                                    }
                                  ]
                                }
                                """.trimIndent(),
                                HttpStatusCode.OK,
                                jsonHeaders,
                            )
                        else -> respond("""{"results":[]}""", HttpStatusCode.OK, jsonHeaders)
                    }
                }
            val client = PluggyOpenFinanceClient(httpClient = HttpClient(mockEngine))
            val account = OpenFinanceAccount("acc-1", "item-1", "Nubank", "Cartão", type = OpenFinanceAccountType.CREDIT)
            val txs = client.fetchTransactions("api-key", account, LocalDate(2026, 11, 1), LocalDate(2026, 12, 1))
            assertEquals(1, txs.size)
            val tx = txs.first()
            assertEquals("Compra no débito|PAGUE MENOS FILIAL 42", tx.descriptionRaw)
            assertEquals("CARTAO_DEBITO", tx.operationType)
            assertEquals("Pague Menos", tx.merchantName)
            assertEquals("Empreendimentos Pague Menos S/A", tx.merchantBusinessName)
            assertEquals("06626253000151", tx.merchantCnpj)
            assertEquals("4771701", tx.merchantCnae)
            assertEquals("Pague Menos SA", tx.counterpartyName)
            assertEquals("06.626.253/0001-51", tx.counterpartyDocument)
            assertEquals("4821", tx.cardLastDigits)
            assertEquals(19_960L, tx.totalPurchaseCents)
            assertEquals(LocalDate(2026, 11, 1), tx.purchaseDate)
            assertEquals("bill-dec", tx.billId)
            assertEquals(5912, tx.payeeMcc)
            assertEquals(YearMonth(2026, 12), tx.billForecastMonth)
            assertEquals("2026-11-01T12:00:00.000Z", tx.transactionDateTime)
            assertEquals("INSTALLMENT", tx.paymentType)
            assertEquals("OTHER", tx.feeType)

            val investments = client.fetchInvestments("api-key", OpenFinanceItemInfo("item-1", "Inter", "UPDATED"))
            assertEquals(1, investments.size)
            val inv = investments.first()
            assertEquals(1_525_040L, inv.balanceCents)
            assertEquals(25_040L, inv.profitCents)
            assertEquals(3_756L, inv.taxesCents)
            assertEquals("CDB123", inv.code)
            assertEquals("BRCDB00001", inv.isin)
            assertEquals("Banco Inter", inv.issuer)
            assertEquals("102% CDI", inv.rateDisplay)
            assertEquals(LocalDate(2028, 6, 15), inv.dueDate)
        }

    @Test
    fun detectsDynamicConnectedOwnerTransfersAndExpandedInstallmentFormats() {
        val connectedAccounts =
            listOf(
                OpenFinanceAccount(
                    id = "acc-1",
                    itemId = "item-1",
                    institutionName = "Itaú",
                    name = "Conta",
                    type = OpenFinanceAccountType.BANK,
                    ownerName = "MARIA CLARA PEREIRA",
                    ownerTaxNumber = "12345678901",
                ),
                OpenFinanceAccount(
                    id = "acc-2",
                    itemId = "item-2",
                    institutionName = "Nubank",
                    name = "Conta",
                    type = OpenFinanceAccountType.BANK,
                    ownerName = "JOAO PEDRO COSTA",
                    ownerTaxNumber = "98765432100",
                ),
            )

        assertTrue(
            OpenFinanceTransactionMapper.isConnectedOwnerTransfer(
                description = "Pix enviado Joao Pedro Costa",
                counterpartyName = "JOAO PEDRO COSTA",
                counterpartyDocument = null,
                operationType = "PIX",
                connectedAccounts = connectedAccounts,
            ),
        )
        assertTrue(
            OpenFinanceTransactionMapper.isConnectedOwnerTransfer(
                description = "Transferencia enviada pelo Pix",
                counterpartyName = "Outro Nome",
                counterpartyDocument = "***.456.789-**",
                operationType = "PIX",
                connectedAccounts = connectedAccounts,
            ),
        )
        assertFalse(
            OpenFinanceTransactionMapper.isConnectedOwnerTransfer(
                description = "Pix enviado Padaria Sao Joao",
                counterpartyName = "PADARIA SAO JOAO LTDA",
                counterpartyDocument = "11222333000199",
                operationType = "PIX",
                connectedAccounts = connectedAccounts,
            ),
        )

        assertEquals(3 to 12, OpenFinanceTransactionMapper.parseInstallmentFraction("ANUIDADE PARC 3/12"))
        assertEquals(2 to 10, OpenFinanceTransactionMapper.parseInstallmentFraction("LOJA X Parcela 02 de 10"))
        assertEquals(1 to 6, OpenFinanceTransactionMapper.parseInstallmentFraction("Mercado Livre (1/6)"))
    }

    @Test
    fun preservesExternalSelfNamedSalaryWhileFilteringPiggyBanksCarryOverAndBillBoletos() {
        val categories =
            listOf(
                Category("cat-market", "Mercado", CategoryType.VARIABLE),
                Category("cat-clothing", "Vestuário", CategoryType.VARIABLE),
                Category("cat-health", "Saúde", CategoryType.ESSENTIAL),
                Category("cat-other", "Outros", CategoryType.VARIABLE),
            )
        val accounts =
            mapOf(
                "acc-itau" to
                    OpenFinanceAccount(
                        id = "acc-itau",
                        itemId = "item-1",
                        institutionName = "Itaú",
                        name = "Conta",
                        type = OpenFinanceAccountType.BANK,
                        ownerName = "JOAO CARLOS SILVA",
                        ownerTaxNumber = "12345678901",
                    ),
                "acc-mp" to
                    OpenFinanceAccount(
                        id = "acc-mp",
                        itemId = "item-2",
                        institutionName = "Mercado Pago",
                        name = "Conta",
                        type = OpenFinanceAccountType.BANK,
                        ownerName = "JOAO CARLOS SILVA",
                        ownerTaxNumber = "12345678901",
                    ),
                "acc-card" to
                    OpenFinanceAccount(
                        id = "acc-card",
                        itemId = "item-3",
                        institutionName = "Caixa",
                        name = "Elo Nanquim",
                        type = OpenFinanceAccountType.CREDIT,
                        mappedCreditCardId = "card-elo",
                    ),
            )

        val txs =
            listOf(
                // Unpaired external salary in owner's own name (from external PJ bank) -> MUST BE KEPT!
                OpenFinanceTransaction(
                    externalId = "tx-ext-salary",
                    accountId = "acc-itau",
                    itemId = "item-1",
                    institutionName = "Itaú",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 27),
                    description = "Pix recebido JOAO CARLOS SILVA",
                    amountCents = 1_250_000L,
                    direction = OpenFinanceDirection.CREDIT,
                    operationType = "PIX",
                    counterpartyName = "JOAO CARLOS SILVA",
                ),
                // Piggy-bank reserve sweep -> MUST BE FILTERED!
                OpenFinanceTransaction(
                    externalId = "tx-piggy-out",
                    accountId = "acc-mp",
                    itemId = "item-2",
                    institutionName = "Mercado Pago",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 27),
                    description = "Dinheiro reservado Reserva",
                    amountCents = 500_000L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                // RDB redemption -> MUST BE FILTERED!
                OpenFinanceTransaction(
                    externalId = "tx-rdb-in",
                    accountId = "acc-itau",
                    itemId = "item-1",
                    institutionName = "Itaú",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 12, 1),
                    description = "Resgate RDB",
                    amountCents = 16_611L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
                // Credit card carry-over summary line -> MUST BE FILTERED!
                OpenFinanceTransaction(
                    externalId = "tx-carryover",
                    accountId = "acc-card",
                    itemId = "item-3",
                    institutionName = "Caixa",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 22),
                    description = "Total da Fatura Anterior",
                    amountCents = 607_298L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                // Credit card bill payment boleto -> MUST BE FILTERED!
                OpenFinanceTransaction(
                    externalId = "tx-card-boleto",
                    accountId = "acc-card",
                    itemId = "item-3",
                    institutionName = "Caixa",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 28),
                    description = "PAGTO.BOLETO",
                    amountCents = 607_272L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
                // Installment purchase -> detected & categorized as Saúde (not Outros!)
                OpenFinanceTransaction(
                    externalId = "tx-inst-drugstore",
                    accountId = "acc-card",
                    itemId = "item-3",
                    institutionName = "Caixa",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 11),
                    description = "Drogaria Globo 1/3",
                    amountCents = 33_300L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
            )

        val review =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = txs,
                accountsById = accounts,
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = emptyList(),
                existingIncomes = emptyList(),
                categories = categories,
                hasConnectedCreditCard = true,
                today = LocalDate(2026, 12, 1),
            ).associateBy { it.transaction.externalId }

        assertTrue(review["tx-ext-salary"]!!.selected, "Unpaired external self-named salary must remain real income")
        assertFalse(review["tx-ext-salary"]!!.isInternalTransfer)

        assertFalse(review["tx-piggy-out"]!!.selected)
        assertTrue(review["tx-piggy-out"]!!.isInternalTransfer)

        assertFalse(review["tx-rdb-in"]!!.selected)
        assertTrue(review["tx-rdb-in"]!!.isInternalTransfer)

        assertFalse(review["tx-carryover"]!!.selected)
        assertTrue(review["tx-carryover"]!!.isInvoiceNoise)

        assertFalse(review["tx-card-boleto"]!!.selected)
        assertTrue(review["tx-card-boleto"]!!.isInvoiceNoise)

        val detected =
            OpenFinanceTransactionMapper.detectStructuredInstallments(
                transactions = txs,
                existingPlans = emptyList(),
                accountsById = accounts,
                fallbackCategoryId = "cat-other",
                currentMonth = YearMonth(2026, 12),
                categories = categories,
            )
        assertEquals(1, detected.size)
        assertEquals("cat-health", detected.single().categoryId)
    }

    @Test
    fun historicalCleanupPurgesNoiseBackfillsCardsDeactivatesGasSubsAndRecoversExternalSalary() =
        runTest {
            val clockEpoch = Instant.parse("2026-12-01T12:00:00Z")
            val secretStore = InMemorySecretStore()
            val settings = InMemorySettingsRepository()
            val openFinanceRepo = InMemoryOpenFinanceRepository()
            val expenses = InMemoryExpenseRepository()
            val incomes = InMemoryIncomeRepository()
            val subs = InMemorySubscriptionRepository()
            val categories =
                InMemoryCategoryRepository(
                    listOf(
                        Category("cat-subs", "Assinaturas", CategoryType.FIXED),
                        Category("cat-car", "Carro", CategoryType.VARIABLE),
                        Category("cat-other", "Outros", CategoryType.VARIABLE),
                    ),
                )
            val cards = InMemoryCreditCardRepository(listOf(CreditCard("card-nu", "Nubank", 25, 5, true)))
            var nextId = 1

            // Seed polluted historical Open Finance records + 1 manual expense + 1 orphaned deleted salary marker
            val created = Instant.parse("2026-09-18T10:00:00Z")
            expenses.upsert(
                Expense(
                    "exp-piggy",
                    LocalDate(2026, 9, 18),
                    1_100_000L,
                    "cat-other",
                    "Dinheiro reservado Reserva",
                    paymentMethod = PaymentMethod.CASH,
                    createdAt = created,
                ),
            )
            openFinanceRepo.recordImportedTransaction(
                "ext-piggy",
                OpenFinanceProviderId.PLUGGY,
                "acc-nu-bank",
                "EXPENSE",
                "exp-piggy",
                created,
            )

            expenses.upsert(
                Expense(
                    "exp-carry",
                    LocalDate(2026, 9, 21),
                    607_298L,
                    "cat-other",
                    "Total da Fatura Anterior",
                    paymentMethod = PaymentMethod.CREDIT,
                    createdAt = created,
                ),
            )
            openFinanceRepo.recordImportedTransaction(
                "ext-carry",
                OpenFinanceProviderId.PLUGGY,
                "acc-nu-card",
                "EXPENSE",
                "exp-carry",
                created,
            )

            // Historical credit card purchase missing creditCardId -> must be backfilled to card-nu!
            expenses.upsert(
                Expense(
                    "exp-cc-nocard",
                    LocalDate(2026, 10, 10),
                    15_000L,
                    "cat-other",
                    "Loja Centro",
                    paymentMethod = PaymentMethod.CREDIT,
                    createdAt = created,
                    creditCardId = null,
                ),
            )
            openFinanceRepo.recordImportedTransaction(
                "ext-cc-nocard",
                OpenFinanceProviderId.PLUGGY,
                "acc-nu-card",
                "EXPENSE",
                "exp-cc-nocard",
                created,
            )

            // Manual expense with similar name must NEVER be touched (not in open_finance_imported_tx)
            expenses.upsert(
                Expense(
                    "exp-manual",
                    LocalDate(2026, 10, 12),
                    20_000L,
                    "cat-other",
                    "Dinheiro guardado manual",
                    paymentMethod = PaymentMethod.CASH,
                    createdAt = created,
                ),
            )

            // Historical noisy income (Resgate RDB) -> must be deleted!
            incomes.upsert(
                IncomeEntry("inc-rdb", LocalDate(2026, 11, 30), 8_400L, "Resgate RDB", IncomeKind.INCOME, created),
            )
            openFinanceRepo.recordImportedTransaction("ext-rdb", OpenFinanceProviderId.PLUGGY, "acc-nu-bank", "INCOME", "inc-rdb", created)

            // Orphaned marker from v3.3.0 deleting external self-named salary -> MUST BE RECOVERED!
            openFinanceRepo.recordImportedTransaction(
                "ext-ext-salary",
                OpenFinanceProviderId.PLUGGY,
                "acc-nu-bank",
                "INCOME",
                "inc-deleted-salary",
                created,
            )

            // False-positive gas station subscription -> must be deactivated!
            subs.upsert(Subscription("sub-gas", "Pagamento Posto valentim", 10_000L, 27, "cat-subs", true, YearMonth(2026, 11)))
            subs.upsert(Subscription("sub-real", "YouTube Premium", 5_390L, 2, "cat-subs", true, YearMonth(2026, 2)))

            val provider =
                object : OpenFinanceProvider {
                    override val id: OpenFinanceProviderId = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ): String = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ): OpenFinanceItemInfo = OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ): List<OpenFinanceAccount> =
                        listOf(
                            OpenFinanceAccount(
                                "acc-nu-bank",
                                item.itemId,
                                "Nubank",
                                "Conta",
                                type = OpenFinanceAccountType.BANK,
                                ownerName = "MARIA CLARA PEREIRA",
                                ownerTaxNumber = "12345678901",
                            ),
                            OpenFinanceAccount("acc-nu-card", item.itemId, "Nubank", "Cartão", type = OpenFinanceAccountType.CREDIT),
                        )

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ): List<OpenFinanceTransaction> =
                        if (account.type == OpenFinanceAccountType.BANK) {
                            listOf(
                                OpenFinanceTransaction(
                                    externalId = "ext-ext-salary",
                                    accountId = account.id,
                                    itemId = account.itemId,
                                    institutionName = "Nubank",
                                    accountType = OpenFinanceAccountType.BANK,
                                    date = LocalDate(2026, 11, 27),
                                    description = "Pix recebido MARIA CLARA PEREIRA",
                                    amountCents = 1_250_000L,
                                    direction = OpenFinanceDirection.CREDIT,
                                    operationType = "PIX",
                                    counterpartyName = "MARIA CLARA PEREIRA",
                                ),
                            )
                        } else {
                            emptyList()
                        }
                }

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
                    subscriptionRepository = subs,
                    now = { clockEpoch },
                    idFactory = { prefix -> "${prefix}_${nextId++}" },
                )
            service.saveConfigAndDiscoverAccounts(
                "cid",
                "csec",
                listOf("item-nu"),
                autoImportWithoutReview = true,
                liveAutoSyncEnabled = false,
            )
            assertTrue(service.syncNow())

            // Noise expenses purged, manual preserved, creditCardId backfilled
            assertNull(expenses.getById("exp-piggy"))
            assertNull(expenses.getById("exp-carry"))
            assertEquals("card-nu", expenses.getById("exp-cc-nocard")?.creditCardId)
            assertTrue(expenses.getById("exp-manual") != null)

            // Noisy RDB income purged, deleted external salary recovered!
            assertNull(incomes.getById("inc-rdb"))
            assertEquals(1, incomes.stored.size)
            assertEquals(1_250_000L, incomes.stored.single().amountCents)

            // Gas station sub deactivated, real sub untouched
            assertFalse(subs.list().first { it.id == "sub-gas" }.active)
            assertTrue(subs.list().first { it.id == "sub-real" }.active)
        }

    @Test
    fun pluggyClientParsesBillClosingDatePaymentsAndClampsNegativeTotals() =
        runTest {
            val mockEngine =
                MockEngine { request ->
                    val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    when (request.url.encodedPath) {
                        "/bills" ->
                            respond(
                                """
                                {
                                  "results": [
                                    {
                                      "id": "bill-paid",
                                      "dueDate": "2026-12-03T00:00:00.000Z",
                                      "billClosingDate": "2026-11-26T00:00:00.000Z",
                                      "totalAmount": 3009.1294,
                                      "minimumPaymentAmount": 315.16,
                                      "payments": [
                                        {
                                          "paymentDate": "2026-11-27T00:00:00.000Z",
                                          "amount": 3009.13,
                                          "valueType": "FULL_PAYMENT"
                                        }
                                      ]
                                    },
                                    {
                                      "id": "bill-early-zeroed",
                                      "dueDate": "2026-12-08T00:00:00.000Z",
                                      "billClosingDate": "2026-12-01T00:00:00.000Z",
                                      "totalAmount": -0.0039,
                                      "minimumPaymentAmount": 0,
                                      "payments": []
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
            val account = OpenFinanceAccount("acc-1", "item-1", "Nubank", "gold", type = OpenFinanceAccountType.CREDIT)
            val bills = client.fetchCreditBills("api-key", account)

            assertEquals(2, bills.size)
            val paid = bills.first { it.id == "bill-paid" }
            assertEquals(LocalDate(2026, 11, 26), paid.closingDate)
            assertEquals(LocalDate(2026, 12, 3), paid.dueDate)
            assertEquals(300_913L, paid.totalAmountCents)
            assertEquals(300_913L, paid.paidAmountCents)
            assertTrue(paid.isPaid)

            val earlyZeroed = bills.first { it.id == "bill-early-zeroed" }
            assertEquals(LocalDate(2026, 12, 1), earlyZeroed.closingDate)
            assertEquals(0L, earlyZeroed.totalAmountCents)
        }

    @Test
    fun billDueAccountingAnchorsClosedAndOpenPendingCardTxsAndExcludesFutureInstallments() {
        val today = LocalDate(2026, 12, 1)
        val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY)
        val categories =
            listOf(
                Category("cat-health", "Saúde", CategoryType.VARIABLE),
                Category("cat-other", "Outros", CategoryType.VARIABLE),
            )
        val accounts =
            mapOf(
                "acc-gold" to
                    OpenFinanceAccount(
                        id = "acc-gold",
                        itemId = "item-nu",
                        institutionName = "Nubank",
                        name = "gold",
                        type = OpenFinanceAccountType.CREDIT,
                        mappedCreditCardId = "card-gold",
                    ),
                "acc-mp" to
                    OpenFinanceAccount(
                        id = "acc-mp",
                        itemId = "item-mp",
                        institutionName = "Mercado Pago",
                        name = "Mercado Pago",
                        type = OpenFinanceAccountType.CREDIT,
                        mappedCreditCardId = "card-mp",
                    ),
            )
        val bills =
            listOf(
                OpenFinanceCreditBill(
                    id = "bill-gold-dec",
                    accountId = "acc-gold",
                    dueDate = LocalDate(2026, 12, 3),
                    closingDate = LocalDate(2026, 11, 26),
                    totalAmountCents = 300_913L,
                ),
                OpenFinanceCreditBill(
                    id = "bill-mp-nov",
                    accountId = "acc-mp",
                    dueDate = LocalDate(2026, 11, 4),
                    closingDate = LocalDate(2026, 10, 29),
                    totalAmountCents = 0L,
                ),
            )
        val txs =
            listOf(
                // 1) Closed bill posted tx purchased Nov 11 -> anchored to dueDate Dec 3, purchaseDate preserved
                OpenFinanceTransaction(
                    externalId = "tx-gold-closed",
                    accountId = "acc-gold",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 11),
                    description = "Drogaria Globo 1/3",
                    amountCents = 33_300L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "POSTED",
                    installmentNumber = 1,
                    totalInstallments = 3,
                    purchaseDate = LocalDate(2026, 11, 11),
                    billId = "bill-gold-dec",
                ),
                // 2) Open-bill PENDING tx with date <= latest closed date (Nov 25, billId=null) -> rolls to Jan 3 bill!
                OpenFinanceTransaction(
                    externalId = "tx-gold-open-late",
                    accountId = "acc-gold",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 25),
                    description = "Cafe No Ponto",
                    amountCents = 1_150L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "PENDING",
                ),
                // 3) Open-bill PENDING installment 2/3 posted on closing day Nov 26 -> rolls to Jan 3 bill!
                OpenFinanceTransaction(
                    externalId = "tx-gold-open-inst2",
                    accountId = "acc-gold",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 26),
                    description = "Drogaria Globo 2/3",
                    amountCents = 33_300L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "PENDING",
                    installmentNumber = 2,
                    totalInstallments = 3,
                    purchaseDate = LocalDate(2026, 11, 11),
                ),
                // 4) Future-bill PENDING installment 3/3 on Jan 11 (> openClose Dec 26) -> EXCLUDED from expenses!
                OpenFinanceTransaction(
                    externalId = "tx-gold-future-inst3",
                    accountId = "acc-gold",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2027, 1, 11),
                    description = "Drogaria Globo 3/3",
                    amountCents = 33_300L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "PENDING",
                    installmentNumber = 3,
                    totalInstallments = 3,
                    purchaseDate = LocalDate(2026, 11, 11),
                ),
                // 5) Mercado Pago unbilled Nov purchase (PENDING, Nov 15) -> due Dec 4
                OpenFinanceTransaction(
                    externalId = "tx-mp-dec-bill",
                    accountId = "acc-mp",
                    itemId = "item-mp",
                    institutionName = "Mercado Pago",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 15),
                    description = "Selfit Academia",
                    amountCents = 10_990L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "PENDING",
                ),
                // 6) Mercado Pago Dec open-bill purchase (PENDING, Dec 25 <= Dec 29) -> due Jan 4
                OpenFinanceTransaction(
                    externalId = "tx-mp-jan-bill",
                    accountId = "acc-mp",
                    itemId = "item-mp",
                    institutionName = "Mercado Pago",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 12, 25),
                    description = "Mercado Livre 2/2",
                    amountCents = 25_499L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "PENDING",
                    installmentNumber = 2,
                    totalInstallments = 2,
                    purchaseDate = LocalDate(2026, 11, 13),
                ),
            )

        val review =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = txs,
                accountsById = accounts,
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = emptyList(),
                existingIncomes = emptyList(),
                categories = categories,
                hasConnectedCreditCard = true,
                today = today,
                cycleConfig = cycleConfig,
                creditBills = bills,
            )

        val byId = review.associateBy { it.transaction.externalId }
        assertNull(byId["tx-gold-future-inst3"]) // future installment excluded from expenses
        assertEquals(LocalDate(2026, 12, 3), byId["tx-gold-closed"]!!.transaction.date)
        assertEquals(LocalDate(2026, 11, 11), byId["tx-gold-closed"]!!.transaction.purchaseDate)
        assertEquals(LocalDate(2027, 1, 3), byId["tx-gold-open-late"]!!.transaction.date)
        assertEquals(LocalDate(2026, 11, 25), byId["tx-gold-open-late"]!!.transaction.purchaseDate)
        assertEquals(LocalDate(2027, 1, 3), byId["tx-gold-open-inst2"]!!.transaction.date)
        assertEquals(LocalDate(2026, 12, 4), byId["tx-mp-dec-bill"]!!.transaction.date)
        assertEquals(LocalDate(2027, 1, 4), byId["tx-mp-jan-bill"]!!.transaction.date)

        // Meanwhile structured installment detection aligns Drogaria Globo 1/3..3/3 to cycles 2026-12..2027-02
        val detected =
            OpenFinanceTransactionMapper.detectStructuredInstallments(
                transactions = txs,
                existingPlans = emptyList(),
                accountsById = accounts,
                fallbackCategoryId = "cat-other",
                currentMonth = YearMonth(2026, 12),
                categories = categories,
                creditBills = bills,
                cycleConfig = cycleConfig,
            )
        val globo = detected.first { it.name.contains("Drogaria Globo", ignoreCase = true) }
        assertEquals(YearMonth(2026, 12), globo.startYearMonth)
        assertEquals(YearMonth(2027, 2), globo.endYearMonth)
    }

    @Test
    fun internalTransferPairingPreservesNonTransferPaymentsAndThirdPartyPix() {
        val categories =
            listOf(
                Category("cat-car", "Carro", CategoryType.VARIABLE),
                Category("cat-other", "Outros", CategoryType.VARIABLE),
            )
        val accounts =
            mapOf(
                "acc-mp" to
                    OpenFinanceAccount(
                        id = "acc-mp",
                        itemId = "item-mp",
                        institutionName = "Mercado Pago",
                        name = "Conta MP",
                        type = OpenFinanceAccountType.BANK,
                        ownerName = "Joao Silva",
                        ownerTaxNumber = "11122233344",
                    ),
                "acc-nu" to
                    OpenFinanceAccount(
                        id = "acc-nu",
                        itemId = "item-nu",
                        institutionName = "Nubank",
                        name = "Conta Nu",
                        type = OpenFinanceAccountType.BANK,
                        ownerName = "Maria Souza",
                        ownerTaxNumber = "55566677788",
                    ),
            )
        val txs =
            listOf(
                // Gas station payment (op=OUTROS) + unrelated RDB redemption of exact same R$ 150 -> gas MUST stay!
                OpenFinanceTransaction(
                    externalId = "tx-gas",
                    accountId = "acc-mp",
                    itemId = "item-mp",
                    institutionName = "Mercado Pago",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 20),
                    description = "Pagamento Posto Central",
                    operationType = "OUTROS",
                    amountCents = 15_000L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                OpenFinanceTransaction(
                    externalId = "tx-rdb",
                    accountId = "acc-nu",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 20),
                    description = "Resgate RDB",
                    operationType = "RESGATE_APLIC_FINANCEIRA",
                    amountCents = 15_000L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
                // Two unrelated third-party Pix of same amount R$ 490 -> BOTH must stay!
                OpenFinanceTransaction(
                    externalId = "tx-pix-third-out",
                    accountId = "acc-mp",
                    itemId = "item-mp",
                    institutionName = "Mercado Pago",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 15),
                    description = "Pix enviado Carlos Pereira",
                    counterpartyName = "Carlos Pereira",
                    operationType = "PIX",
                    amountCents = 49_000L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                OpenFinanceTransaction(
                    externalId = "tx-pix-third-in",
                    accountId = "acc-nu",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 15),
                    description = "Pix recebido Roberto Lima",
                    counterpartyName = "Roberto Lima",
                    operationType = "PIX",
                    amountCents = 49_000L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
                // Genuine household internal transfer Joao -> Maria (R$ 500) -> BOTH filtered as internal!
                OpenFinanceTransaction(
                    externalId = "tx-own-out",
                    accountId = "acc-mp",
                    itemId = "item-mp",
                    institutionName = "Mercado Pago",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 27),
                    description = "Pix enviado Maria Souza",
                    counterpartyName = "Maria Souza",
                    operationType = "PIX",
                    amountCents = 50_000L,
                    direction = OpenFinanceDirection.DEBIT,
                ),
                OpenFinanceTransaction(
                    externalId = "tx-own-in",
                    accountId = "acc-nu",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.BANK,
                    date = LocalDate(2026, 11, 27),
                    description = "Pix recebido Joao Silva",
                    counterpartyName = "Joao Silva",
                    operationType = "PIX",
                    amountCents = 50_000L,
                    direction = OpenFinanceDirection.CREDIT,
                ),
            )

        val review =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = txs,
                accountsById = accounts,
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = emptyList(),
                existingIncomes = emptyList(),
                categories = categories,
                hasConnectedCreditCard = false,
                today = LocalDate(2026, 12, 1),
            ).associateBy { it.transaction.externalId }

        assertTrue(review["tx-gas"]!!.selected)
        assertFalse(review["tx-gas"]!!.isInternalTransfer)
        assertTrue(review["tx-rdb"]!!.isInternalTransfer)
        assertTrue(review["tx-pix-third-out"]!!.selected)
        assertTrue(review["tx-pix-third-in"]!!.selected)
        assertTrue(review["tx-own-out"]!!.isInternalTransfer)
        assertTrue(review["tx-own-in"]!!.isInternalTransfer)
    }

    @Test
    fun syncServiceMapsMultipleSameBankCreditCardsUniquelyAndRequiresTwoCyclesForRecurringBills() =
        runTest {
            val clockEpoch = Instant.parse("2026-12-01T12:00:00Z")
            val secretStore = InMemorySecretStore()
            val settings = InMemorySettingsRepository()
            val openFinanceRepo = InMemoryOpenFinanceRepository()
            val categories =
                InMemoryCategoryRepository(
                    listOf(
                        Category("cat-home", "Moradia", CategoryType.FIXED),
                        Category("cat-other", "Outros", CategoryType.VARIABLE),
                    ),
                )
            val cards = InMemoryCreditCardRepository(emptyList())
            val expenses = InMemoryExpenseRepository()
            val incomes = InMemoryIncomeRepository()
            val subs = InMemorySubscriptionRepository()
            val schedules = InMemoryScheduleRepository()
            var nextId = 1

            val provider =
                object : OpenFinanceProvider {
                    override val id = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ) = "api-key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ) = when (itemId) {
                        "item-itau" -> OpenFinanceItemInfo(itemId, "Itaú", "UPDATED")
                        "item-nu-1" -> OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")
                        else -> OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")
                    }

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = when (item.itemId) {
                        "item-itau" ->
                            listOf(
                                OpenFinanceAccount("acc-itau-bank", item.itemId, "Itaú", "Conta", type = OpenFinanceAccountType.BANK),
                                OpenFinanceAccount(
                                    "acc-itau-click",
                                    item.itemId,
                                    "Itaú",
                                    "Itaú Click Múltiplo MC Plat",
                                    number = "6153",
                                    type = OpenFinanceAccountType.CREDIT,
                                ),
                                OpenFinanceAccount(
                                    "acc-itau-luiza",
                                    item.itemId,
                                    "Itaú",
                                    "CARTAO LUIZA PREF MC GOLD",
                                    number = "8486",
                                    type = OpenFinanceAccountType.CREDIT,
                                    balanceCents = 388_899L,
                                ),
                            )
                        "item-nu-1" ->
                            listOf(
                                OpenFinanceAccount(
                                    "acc-nu-plat",
                                    item.itemId,
                                    "Nubank",
                                    "platinum",
                                    number = "9737",
                                    type = OpenFinanceAccountType.CREDIT,
                                ),
                            )
                        else ->
                            listOf(
                                OpenFinanceAccount(
                                    "acc-nu-gold",
                                    item.itemId,
                                    "Nubank",
                                    "gold",
                                    number = "3987",
                                    type = OpenFinanceAccountType.CREDIT,
                                ),
                            )
                    }

                    override suspend fun fetchCreditBills(
                        apiKey: String,
                        account: OpenFinanceAccount,
                    ) = when (account.id) {
                        "acc-nu-gold" ->
                            listOf(
                                OpenFinanceCreditBill(
                                    id = "bill-gold-dec",
                                    accountId = account.id,
                                    dueDate = LocalDate(2026, 12, 3),
                                    closingDate = LocalDate(2026, 11, 26),
                                    totalAmountCents = 300_913L,
                                ),
                            )
                        else -> emptyList()
                    }

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = if (account.id == "acc-itau-bank") {
                        listOf(
                            // Single-occurrence "Housing" store -> MUST NOT become a subscription!
                            OpenFinanceTransaction(
                                externalId = "tx-oneoff-housing",
                                accountId = account.id,
                                itemId = account.itemId,
                                institutionName = "Itaú",
                                accountType = OpenFinanceAccountType.BANK,
                                date = LocalDate(2026, 11, 10),
                                description = "Santos Construcao",
                                providerCategory = "Housing",
                                amountCents = 42_000L,
                                direction = OpenFinanceDirection.DEBIT,
                            ),
                            // Two cycles of same electricity utility under variant descriptions -> 1 canonical sub!
                            OpenFinanceTransaction(
                                externalId = "tx-eq-oct",
                                accountId = account.id,
                                itemId = account.itemId,
                                institutionName = "Itaú",
                                accountType = OpenFinanceAccountType.BANK,
                                date = LocalDate(2026, 10, 12),
                                description = "Equatorial Piaui Distribuidora de Energia S.A.",
                                providerCategory = "Electricity",
                                amountCents = 32_500L,
                                direction = OpenFinanceDirection.DEBIT,
                            ),
                            OpenFinanceTransaction(
                                externalId = "tx-eq-nov",
                                accountId = account.id,
                                itemId = account.itemId,
                                institutionName = "Itaú",
                                accountType = OpenFinanceAccountType.BANK,
                                date = LocalDate(2026, 11, 12),
                                description = "Equatorial Piaui",
                                providerCategory = "Electricity",
                                amountCents = 34_100L,
                                direction = OpenFinanceDirection.DEBIT,
                            ),
                        )
                    } else {
                        emptyList()
                    }
                }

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
                    scheduleRepository = schedules,
                    subscriptionRepository = subs,
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subs, schedules),
                    now = { clockEpoch },
                    idFactory = { prefix -> "${prefix}_${nextId++}" },
                )
            assertTrue(
                service.saveConfigAndDiscoverAccounts(
                    "cid",
                    "csec",
                    listOf("item-itau", "item-nu-1", "item-nu-2"),
                    autoImportWithoutReview = true,
                    liveAutoSyncEnabled = false,
                ),
            )
            assertTrue(service.syncNow())

            // All 4 credit accounts MUST have 4 unique CreditCard IDs (zero same-bank collisions!)
            val creditAccounts = service.state.value.accounts.filter { it.type == OpenFinanceAccountType.CREDIT }
            assertEquals(4, creditAccounts.size)
            assertEquals(4, creditAccounts.mapNotNull { it.mappedCreditCardId }.toSet().size)

            // Nubank gold CreditCard closing/due days synced from real Pluggy bill (26 / 3)
            val goldCardId = creditAccounts.first { it.id == "acc-nu-gold" }.mappedCreditCardId!!
            val goldCard = cards.list().first { it.id == goldCardId }
            assertEquals(26, goldCard.closingDay)
            assertEquals(3, goldCard.dueDay)

            // Only 1 canonical subscription (Equatorial), zero single-occurrence "Housing" noise!
            val activeSubs = subs.listActive()
            assertEquals(1, activeSubs.size)
            assertTrue(activeSubs.single().name.contains("Equatorial", ignoreCase = true))

            // Credit bills persisted and restored across app restart
            val reloadedService =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = openFinanceRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = expenses,
                    incomeRepository = incomes,
                )
            reloadedService.initialize()
            assertEquals(1, reloadedService.state.value.creditBills.size)
            assertEquals(LocalDate(2026, 11, 26), reloadedService.state.value.creditBills.single().closingDate)
        }

    @Test
    fun postRebuildCleanupRemovesSingleCyclePixDuplicatesRealignsInstallmentsAndPreservesRefundTitle() =
        runTest {
            // 1. Refund title is never truncated by legal suffix cleaner
            assertEquals("Estorno de pagamento", MerchantCleaner.cleanDisplayTitle("Estorno de pagamento"))

            // 2. Canonical merchant key unifies "Pagamento de conta ..." and "Pix • ..." variants
            assertEquals(
                MerchantCleaner.canonicalMerchantKey("Pix • Client Co Servicos de Rede Nordeste"),
                MerchantCleaner.canonicalMerchantKey("Pagamento de conta CLIENT CO SERVICOS DE REDE NORDESTE"),
            )

            // 3. Micro installment rounding credits like AJUSTE CRED PARC S/ JUROS are filtered as noise
            val microCredit =
                OpenFinanceTransaction(
                    externalId = "tx-micro",
                    accountId = "acc-cx",
                    itemId = "item-cx",
                    institutionName = "Caixa",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 10),
                    description = "AJUSTE CRED PARC S/ JUROS",
                    amountCents = 4L,
                    direction = OpenFinanceDirection.CREDIT,
                    status = "PENDING",
                )
            assertTrue(
                OpenFinanceTransactionMapper.isInvoicePaymentNoise(microCredit, isCreditAccount = true, hasConnectedCreditCard = true),
            )

            // 4. Post-import cleanup after full rebuild deactivates single-cycle Pix + canonical dupes
            //    and realigns legacy purchase-month InstallmentPlan dates to 1A bill-due cycles
            val clockEpoch = Instant.parse("2026-12-02T12:00:00Z")
            val secretStore = InMemorySecretStore()
            val settings = InMemorySettingsRepository()
            settings.setString("savings.cycle_mode", BudgetCycleMode.PENULTIMATE_BUSINESS_DAY.id)
            val openFinanceRepo = InMemoryOpenFinanceRepository()
            val categories =
                InMemoryCategoryRepository(
                    listOf(
                        Category("cat-home", "Moradia", CategoryType.FIXED),
                        Category("cat-health", "Saúde", CategoryType.VARIABLE),
                        Category("cat-other", "Outros", CategoryType.VARIABLE),
                    ),
                )
            val cards = InMemoryCreditCardRepository(emptyList())
            val expenses = InMemoryExpenseRepository()
            val incomes = InMemoryIncomeRepository()
            val subs = InMemorySubscriptionRepository()
            val installments = InMemoryInstallmentRepository()
            val schedules = InMemoryScheduleRepository()

            // Seed legacy subscriptions & misaligned installment plan (as if left over before rebuild)
            subs.upsert(Subscription("sub-oneoff", "Pix • Pessoa Unica", 18_000L, 6, "cat-home", true, YearMonth(2026, 5)))
            subs.upsert(
                Subscription(
                    "sub-client-pix",
                    "Pix • Client Co Servicos de Rede Nordeste",
                    7_500L,
                    27,
                    "cat-home",
                    true,
                    YearMonth(2026, 11),
                ),
            )
            subs.upsert(
                Subscription(
                    "sub-client-dup",
                    "Pagamento de conta CLIENT CO SERVICOS DE REDE NORDESTE",
                    3_316L,
                    28,
                    "cat-home",
                    true,
                    YearMonth(2026, 12),
                ),
            )
            val legacyPlan =
                InstallmentPlan(
                    id = "inst-globo",
                    name = "Drogaria Globo Parnaib",
                    totalInstallments = 3,
                    totalAmountCents = 99_900L,
                    monthlyAmountCents = 33_300L,
                    // Legacy off-by-2 start
                    startYearMonth = YearMonth(2026, 10),
                    endYearMonth = YearMonth(2026, 12),
                    categoryId = "cat-health",
                    active = true,
                )
            val createInstallmentPlan = CreateInstallmentPlanUseCase(installments, schedules)
            createInstallmentPlan(legacyPlan)

            val provider =
                object : OpenFinanceProvider {
                    override val id = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ) = "api-key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ) = OpenFinanceItemInfo(itemId, "Nubank", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(
                        OpenFinanceAccount("acc-bank", item.itemId, "Nubank", "Conta", type = OpenFinanceAccountType.BANK),
                        OpenFinanceAccount(
                            "acc-gold",
                            item.itemId,
                            "Nubank",
                            "gold",
                            number = "3987",
                            type = OpenFinanceAccountType.CREDIT,
                        ),
                    )

                    override suspend fun fetchCreditBills(
                        apiKey: String,
                        account: OpenFinanceAccount,
                    ) = if (account.id == "acc-gold") {
                        listOf(
                            OpenFinanceCreditBill(
                                id = "bill-gold-dec",
                                accountId = account.id,
                                dueDate = LocalDate(2026, 12, 3),
                                closingDate = LocalDate(2026, 11, 26),
                                totalAmountCents = 33_300L,
                            ),
                        )
                    } else {
                        emptyList()
                    }

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = when (account.id) {
                        "acc-bank" ->
                            listOf(
                                OpenFinanceTransaction(
                                    externalId = "tx-oneoff",
                                    accountId = account.id,
                                    itemId = account.itemId,
                                    institutionName = "Nubank",
                                    accountType = OpenFinanceAccountType.BANK,
                                    date = LocalDate(2026, 5, 6),
                                    description = "Transferência enviada pelo Pix|Pessoa Unica",
                                    amountCents = 18_000L,
                                    direction = OpenFinanceDirection.DEBIT,
                                ),
                                OpenFinanceTransaction(
                                    externalId = "tx-cc-1",
                                    accountId = account.id,
                                    itemId = account.itemId,
                                    institutionName = "Nubank",
                                    accountType = OpenFinanceAccountType.BANK,
                                    date = LocalDate(2026, 10, 29),
                                    description = "Pix enviado Client Co Servicos de Rede Nordeste",
                                    amountCents = 7_500L,
                                    direction = OpenFinanceDirection.DEBIT,
                                ),
                                OpenFinanceTransaction(
                                    externalId = "tx-cc-2",
                                    accountId = account.id,
                                    itemId = account.itemId,
                                    institutionName = "Nubank",
                                    accountType = OpenFinanceAccountType.BANK,
                                    date = LocalDate(2026, 11, 27),
                                    description = "Pix enviado Client Co Servicos de Rede Nordeste",
                                    amountCents = 7_500L,
                                    direction = OpenFinanceDirection.DEBIT,
                                ),
                            )
                        "acc-gold" ->
                            listOf(
                                OpenFinanceTransaction(
                                    externalId = "tx-globo-1",
                                    accountId = account.id,
                                    itemId = account.itemId,
                                    institutionName = "Nubank",
                                    accountType = OpenFinanceAccountType.CREDIT,
                                    date = LocalDate(2026, 11, 11),
                                    description = "Drogaria Globo Parnaib 1/3",
                                    amountCents = 33_300L,
                                    direction = OpenFinanceDirection.DEBIT,
                                    installmentNumber = 1,
                                    totalInstallments = 3,
                                    billId = "bill-gold-dec",
                                ),
                                OpenFinanceTransaction(
                                    externalId = "tx-globo-2",
                                    accountId = account.id,
                                    itemId = account.itemId,
                                    institutionName = "Nubank",
                                    accountType = OpenFinanceAccountType.CREDIT,
                                    date = LocalDate(2026, 11, 26),
                                    description = "Drogaria Globo Parnaib 2/3",
                                    amountCents = 33_300L,
                                    direction = OpenFinanceDirection.DEBIT,
                                    status = "PENDING",
                                    installmentNumber = 2,
                                    totalInstallments = 3,
                                ),
                            )
                        else -> emptyList()
                    }
                }

            var nextId = 1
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
                    scheduleRepository = schedules,
                    subscriptionRepository = subs,
                    installmentRepository = installments,
                    createInstallmentPlanUseCase = createInstallmentPlan,
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subs, schedules),
                    now = { clockEpoch },
                    idFactory = { prefix -> "${prefix}_${nextId++}" },
                )
            assertTrue(
                service.saveConfigAndDiscoverAccounts(
                    "cid",
                    "csec",
                    listOf("item-nu"),
                    autoImportWithoutReview = true,
                    liveAutoSyncEnabled = false,
                ),
            )
            assertTrue(service.rebuildLedgerFromOpenFinance())

            // One-off Pix and duplicate Client Co MUST be deactivated after rebuild!
            assertFalse(subs.list().first { it.id == "sub-oneoff" }.active)
            assertFalse(subs.list().first { it.id == "sub-client-dup" }.active)
            assertTrue(subs.list().first { it.id == "sub-client-pix" }.active)

            // Legacy Drogaria Globo 3x plan MUST be realigned to 2026-12 .. 2027-02
            // with 2026-12 & 2027-01 reconciled PAID and 2027-02 (R$ 333,00) remaining DUE!
            val updatedPlan = installments.list().first { it.id == "inst-globo" }
            assertEquals(YearMonth(2026, 12), updatedPlan.startYearMonth)
            assertEquals(YearMonth(2027, 2), updatedPlan.endYearMonth)
            assertEquals(0L, schedules.commitmentsForMonth(YearMonth(2026, 12)))
            assertEquals(0L, schedules.commitmentsForMonth(YearMonth(2027, 1)))
            assertEquals(33_300L, schedules.commitmentsForMonth(YearMonth(2027, 2)))
        }

    @Test
    fun v342CleanupRepairsLegacyTruncatedRefundIncomeTitle() =
        runTest {
            val clockEpoch = Instant.parse("2026-12-02T12:00:00Z")
            val settings = InMemorySettingsRepository()
            val secretStore = InMemorySecretStore()
            val openFinanceRepo = InMemoryOpenFinanceRepository()
            val categories = InMemoryCategoryRepository(listOf(Category("cat-other", "Outros", CategoryType.VARIABLE)))
            val cards = InMemoryCreditCardRepository(emptyList())
            val expenses = InMemoryExpenseRepository()
            val incomes = InMemoryIncomeRepository()

            settings.setString("openfinance.cleanup_version", "v341")
            incomes.upsert(
                IncomeEntry(
                    id = "inc-estorno",
                    receivedAt = LocalDate(2026, 12, 3),
                    amountCents = 10_000L,
                    description = "Estorno de",
                    kind = IncomeKind.REFUND,
                    createdAt = clockEpoch,
                ),
            )
            openFinanceRepo.recordImportedTransaction(
                externalId = "ext-estorno",
                provider = OpenFinanceProviderId.PLUGGY,
                accountId = "acc-card",
                targetKind = "INCOME",
                targetId = "inc-estorno",
                importedAt = clockEpoch,
            )
            openFinanceRepo.upsertEntityMetadata(
                OpenFinanceEntityMetadata(
                    entityKind = OpenFinanceEntityKind.INCOME,
                    entityId = "inc-estorno",
                    externalId = "ext-estorno",
                    institutionName = "Nubank",
                    accountName = "gold",
                    descriptionRaw = "Estorno de pagamento",
                    syncedAtIso = clockEpoch.toString(),
                ),
            )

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
                            name = "gold",
                            type = OpenFinanceAccountType.CREDIT,
                        ),
                    )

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
                    openFinanceRepository = openFinanceRepo,
                    categoryRepository = categories,
                    creditCardRepository = cards,
                    expenseRepository = expenses,
                    incomeRepository = incomes,
                    now = { clockEpoch },
                    idFactory = { prefix -> "${prefix}_${nextId++}" },
                )
            assertTrue(
                service.saveConfigAndDiscoverAccounts(
                    "cid",
                    "csec",
                    listOf("item-nu"),
                    autoImportWithoutReview = true,
                    liveAutoSyncEnabled = false,
                ),
            )
            assertTrue(service.syncNow())

            assertEquals("Estorno de pagamento", incomes.getById("inc-estorno")?.description)
        }

    @Test
    fun v350CleanupCompletesPrepaidInstallmentsByHighestNumberAndReconcilesRenamedSubscriptionsByMatchKeyword() =
        runTest {
            val clockEpoch = Instant.parse("2026-12-02T12:00:00Z")
            val settings = InMemorySettingsRepository()
            settings.setString("finance.cycle_mode", BudgetCycleMode.PENULTIMATE_BUSINESS_DAY.id)
            settings.setString("openfinance.cleanup_version", "v342")
            val secretStore = InMemorySecretStore()
            val openFinanceRepo = InMemoryOpenFinanceRepository()
            val categories =
                InMemoryCategoryRepository(
                    listOf(
                        Category("cat-home", "Moradia", CategoryType.VARIABLE),
                        Category("cat-other", "Outros", CategoryType.VARIABLE),
                    ),
                )
            val cards = InMemoryCreditCardRepository(emptyList())
            val expenses = InMemoryExpenseRepository()
            val incomes = InMemoryIncomeRepository()
            val subs = InMemorySubscriptionRepository()
            val installments = InMemoryInstallmentRepository()
            val schedules = InMemoryScheduleRepository()

            // Prepaid installment plan erroneously extended to 2026-12 when 12/12 already posted in 2026-09
            val prepaidPlan =
                InstallmentPlan(
                    id = "inst-prepaid",
                    name = "Sao Francisco Auto Cen",
                    totalInstallments = 12,
                    totalAmountCents = 226_044L,
                    monthlyAmountCents = 18_837L,
                    startYearMonth = YearMonth(2026, 1),
                    endYearMonth = YearMonth(2026, 12),
                    categoryId = "cat-other",
                    active = true,
                )
            val createInstallmentPlan = CreateInstallmentPlanUseCase(installments, schedules)
            createInstallmentPlan(prepaidPlan)

            // Renamed subscription ("Aluguel") linked to bank statement via matchKeyword ("Ana Sofia")
            val renamedRent =
                Subscription(
                    id = "sub-rent",
                    name = "Aluguel",
                    amountCents = 231_500L,
                    billingDay = 27,
                    categoryId = "cat-home",
                    active = true,
                    startYearMonth = YearMonth(2026, 12),
                    matchKeyword = "Ana Sofia",
                )
            val upsertSub = UpsertSubscriptionUseCase(subs, schedules)
            upsertSub(renamedRent, monthsAhead = 3, scheduleStartYearMonth = YearMonth(2026, 12))
            expenses.upsert(
                Expense(
                    id = "exp-rent-dec",
                    occurredAt = LocalDate(2026, 11, 27),
                    amountCents = 231_500L,
                    categoryId = "cat-home",
                    note = "Pix • Ana Sofia Prado Brandão",
                    merchant = "Ana Sofia Prado Brandão",
                    paymentMethod = PaymentMethod.PIX,
                    recurrenceType = RecurrenceType.ONE_TIME,
                    createdAt = clockEpoch,
                ),
            )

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
                    ) = OpenFinanceItemInfo(itemId, "Caixa", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(
                        OpenFinanceAccount(
                            id = "acc-caixa",
                            itemId = item.itemId,
                            institutionName = "Caixa",
                            name = "CAIXA ELO",
                            number = "8727",
                            type = OpenFinanceAccountType.CREDIT,
                            creditClosingDay = 23,
                            creditDueDay = 1,
                        ),
                    )

                    override suspend fun fetchCreditBills(
                        apiKey: String,
                        account: OpenFinanceAccount,
                    ) = listOf(
                        OpenFinanceCreditBill(
                            id = "bill-sep",
                            accountId = account.id,
                            dueDate = LocalDate(2026, 9, 1),
                            closingDate = LocalDate(2026, 8, 23),
                            totalAmountCents = 75_348L,
                        ),
                    )

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = listOf(
                        // 9/12 has a LATER tx date than anticipated 12/12!
                        OpenFinanceTransaction(
                            externalId = "tx-sf-9",
                            accountId = account.id,
                            itemId = account.itemId,
                            institutionName = "Caixa",
                            accountType = OpenFinanceAccountType.CREDIT,
                            date = LocalDate(2026, 8, 21),
                            description = "SAO FRANCISCO AUTO CEN",
                            amountCents = 18_837L,
                            direction = OpenFinanceDirection.DEBIT,
                            installmentNumber = 9,
                            totalInstallments = 12,
                            billId = "bill-sep",
                        ),
                        OpenFinanceTransaction(
                            externalId = "tx-sf-12",
                            accountId = account.id,
                            itemId = account.itemId,
                            institutionName = "Caixa",
                            accountType = OpenFinanceAccountType.CREDIT,
                            date = LocalDate(2026, 7, 30),
                            description = "SAO FRANCISCO AUTO CEN",
                            amountCents = 18_837L,
                            direction = OpenFinanceDirection.DEBIT,
                            installmentNumber = 12,
                            totalInstallments = 12,
                            billId = "bill-sep",
                        ),
                    )
                }

            var nextId = 1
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
                    scheduleRepository = schedules,
                    subscriptionRepository = subs,
                    installmentRepository = installments,
                    createInstallmentPlanUseCase = createInstallmentPlan,
                    upsertSubscriptionUseCase = upsertSub,
                    now = { clockEpoch },
                    idFactory = { prefix -> "${prefix}_${nextId++}" },
                )
            assertTrue(
                service.saveConfigAndDiscoverAccounts(
                    "cid",
                    "csec",
                    listOf("item-caixa"),
                    autoImportWithoutReview = true,
                    liveAutoSyncEnabled = false,
                ),
            )
            assertTrue(service.syncNow())

            // Prepaid Sao Francisco MUST be completed (active = false, end = 2026-09) and zero in Dec 2026!
            val updatedPlan = installments.list().first { it.id == "inst-prepaid" }
            assertFalse(updatedPlan.active)
            assertEquals(YearMonth(2026, 9), updatedPlan.endYearMonth)
            // Renamed "Aluguel" MUST be reconciled PAID in Dec 2026 via matchKeyword "Ana Sofia"
            assertEquals(0L, schedules.commitmentsForMonth(YearMonth(2026, 12)))
            // Still active for Jan 2027 (R$ 2.315,00)
            assertEquals(231_500L, schedules.commitmentsForMonth(YearMonth(2027, 1)))
        }

    @Test
    fun detectStructuredInstallmentsDeduplicatesFirstInstallmentCentavoRounding() {
        val account =
            OpenFinanceAccount(
                id = "acc-plat",
                itemId = "item-nu",
                institutionName = "Nubank",
                name = "platinum",
                number = "9737",
                type = OpenFinanceAccountType.CREDIT,
                mappedCreditCardId = "card-plat",
                creditClosingDay = 1,
                creditDueDay = 8,
            )
        val billDec =
            OpenFinanceCreditBill(
                id = "bill-plat-dec",
                accountId = "acc-plat",
                dueDate = LocalDate(2026, 12, 8),
                closingDate = LocalDate(2026, 12, 1),
                totalAmountCents = 203_070L,
            )
        val txs =
            listOf(
                OpenFinanceTransaction(
                    externalId = "tx-magalu-1",
                    accountId = "acc-plat",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 11, 10),
                    description = "Magalu*Magalu Magazi 1/10",
                    amountCents = 23_522L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "POSTED",
                    installmentNumber = 1,
                    totalInstallments = 10,
                    billId = "bill-plat-dec",
                ),
                OpenFinanceTransaction(
                    externalId = "tx-magalu-2",
                    accountId = "acc-plat",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 12, 1),
                    description = "Magalu*Magalu Magazi 2/10",
                    amountCents = 23_517L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "PENDING",
                    installmentNumber = 2,
                    totalInstallments = 10,
                ),
                OpenFinanceTransaction(
                    externalId = "tx-magalu-3",
                    accountId = "acc-plat",
                    itemId = "item-nu",
                    institutionName = "Nubank",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2027, 1, 11),
                    description = "Magalu*Magalu Magazi 3/10",
                    amountCents = 23_517L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "PENDING",
                    installmentNumber = 3,
                    totalInstallments = 10,
                ),
            )
        val detected =
            OpenFinanceTransactionMapper.detectStructuredInstallments(
                transactions = txs,
                existingPlans = emptyList(),
                accountsById = mapOf(account.id to account),
                fallbackCategoryId = "cat-other",
                currentMonth = YearMonth(2026, 12),
                creditBills = listOf(billDec),
                cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.PENULTIMATE_BUSINESS_DAY),
            )

        assertEquals(1, detected.size)
        assertEquals(23_517L, detected.first().monthlyAmountCents)
        assertEquals(10, detected.first().totalInstallments)
        assertEquals(YearMonth(2026, 12), detected.first().startYearMonth)
        assertEquals(YearMonth(2027, 9), detected.first().endYearMonth)
    }

    @Test
    fun incrementalSyncEmitsActivityEventsWithoutDuplicatesAndSkipsInitialOrRebuildSpam() =
        runTest {
            val capturedBatches = mutableListOf<List<OpenFinanceActivityEvent>>()
            val recordingNotifier =
                object : OpenFinanceActivityNotifier {
                    override suspend fun notifyEvents(events: List<OpenFinanceActivityEvent>) {
                        capturedBatches += events
                    }
                }
            var nuBankBalance = 100_000L
            var itauBankBalance = 200_000L
            var refreshCalls = 0
            var currentTxs =
                listOf(
                    OpenFinanceTransaction(
                        externalId = "tx-initial-1",
                        accountId = "acc-nu-bank",
                        itemId = "item-nu",
                        institutionName = "Nubank",
                        accountType = OpenFinanceAccountType.BANK,
                        date = LocalDate(2026, 12, 1),
                        description = "Supermercado Inicial",
                        amountCents = 12_000L,
                        direction = OpenFinanceDirection.DEBIT,
                        operationType = "CARTAO_DEBITO",
                    ),
                )
            val dynamicProvider =
                object : OpenFinanceProvider {
                    override val id: OpenFinanceProviderId = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ): String = "api-key"

                    override suspend fun requestItemRefresh(
                        apiKey: String,
                        itemId: String,
                    ) {
                        refreshCalls++
                    }

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ): OpenFinanceItemInfo =
                        if (itemId == "item-nu") {
                            OpenFinanceItemInfo("item-nu", "Nubank", "UPDATED")
                        } else {
                            OpenFinanceItemInfo("item-itau", "Itaú", "UPDATED")
                        }

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ): List<OpenFinanceAccount> =
                        if (item.itemId == "item-nu") {
                            listOf(
                                OpenFinanceAccount(
                                    id = "acc-nu-bank",
                                    itemId = "item-nu",
                                    institutionName = "Nubank",
                                    name = "Nu Conta",
                                    type = OpenFinanceAccountType.BANK,
                                    balanceCents = nuBankBalance,
                                    ownerName = "MARIA DEMO",
                                ),
                                OpenFinanceAccount(
                                    id = "acc-nu-card",
                                    itemId = "item-nu",
                                    institutionName = "Nubank",
                                    name = "Nubank Gold",
                                    type = OpenFinanceAccountType.CREDIT,
                                    creditClosingDay = 26,
                                    creditDueDay = 3,
                                ),
                            )
                        } else {
                            listOf(
                                OpenFinanceAccount(
                                    id = "acc-itau-bank",
                                    itemId = "item-itau",
                                    institutionName = "Itaú",
                                    name = "Itaú Conta",
                                    type = OpenFinanceAccountType.BANK,
                                    balanceCents = itauBankBalance,
                                    ownerName = "MARIA DEMO",
                                ),
                            )
                        }

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ): List<OpenFinanceTransaction> = currentTxs.filter { it.accountId == account.id }
                }

            var clockSeconds = Instant.parse("2026-12-02T12:00:00Z").epochSeconds
            var nextId = 1
            val service =
                DefaultOpenFinanceSyncService(
                    provider = dynamicProvider,
                    secretStore = InMemorySecretStore(),
                    settingsRepository = InMemorySettingsRepository(),
                    openFinanceRepository = InMemoryOpenFinanceRepository(),
                    categoryRepository =
                        InMemoryCategoryRepository(
                            listOf(Category("cat-other", "Outros", CategoryType.VARIABLE)),
                        ),
                    creditCardRepository = InMemoryCreditCardRepository(emptyList()),
                    expenseRepository = InMemoryExpenseRepository(),
                    incomeRepository = InMemoryIncomeRepository(),
                    scheduleRepository = InMemoryScheduleRepository(),
                    subscriptionRepository = InMemorySubscriptionRepository(),
                    installmentRepository = InMemoryInstallmentRepository(),
                    activityNotifier = recordingNotifier,
                    now = { Instant.fromEpochSeconds(clockSeconds) },
                    idFactory = { prefix -> "${prefix}_${nextId++}" },
                )

            assertTrue(
                service.saveConfigAndDiscoverAccounts(
                    clientId = "cid",
                    clientSecret = "csec",
                    itemIds = listOf("item-nu", "item-itau"),
                    autoImportWithoutReview = true,
                    liveAutoSyncEnabled = true,
                ),
            )
            // 1) Initial baseline sync must emit ZERO notifications (never spam existing history)
            assertTrue(service.syncNow(forceRefreshUpstream = false, fullHistory = false, silent = false))
            assertTrue(capturedBatches.isEmpty())

            // 2) Incremental sync with new purchase, Pix transfer out, income + balance up, refund,
            //    internal transfer pair, pure balance increase on Itaú, and an old >7d backfill
            nuBankBalance = 150_000L
            itauBankBalance = 235_000L
            currentTxs =
                currentTxs +
                listOf(
                    OpenFinanceTransaction(
                        externalId = "tx-new-card",
                        accountId = "acc-nu-card",
                        itemId = "item-nu",
                        institutionName = "Nubank",
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 12, 2),
                        purchaseDate = LocalDate(2026, 12, 2),
                        description = "Cafeteria Central",
                        amountCents = 2_450L,
                        direction = OpenFinanceDirection.DEBIT,
                    ),
                    OpenFinanceTransaction(
                        externalId = "tx-new-pix-out",
                        accountId = "acc-nu-bank",
                        itemId = "item-nu",
                        institutionName = "Nubank",
                        accountType = OpenFinanceAccountType.BANK,
                        date = LocalDate(2026, 12, 2),
                        description = "Pix enviado Padaria Sol",
                        amountCents = 4_500L,
                        direction = OpenFinanceDirection.DEBIT,
                        operationType = "PIX",
                    ),
                    OpenFinanceTransaction(
                        externalId = "tx-new-income",
                        accountId = "acc-nu-bank",
                        itemId = "item-nu",
                        institutionName = "Nubank",
                        accountType = OpenFinanceAccountType.BANK,
                        date = LocalDate(2026, 12, 2),
                        description = "Pix recebido Cliente Freelance",
                        amountCents = 50_000L,
                        direction = OpenFinanceDirection.CREDIT,
                        operationType = "PIX",
                    ),
                    OpenFinanceTransaction(
                        externalId = "tx-new-refund",
                        accountId = "acc-nu-card",
                        itemId = "item-nu",
                        institutionName = "Nubank",
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 12, 2),
                        purchaseDate = LocalDate(2026, 12, 2),
                        description = "Estorno Loja Online",
                        amountCents = 8_990L,
                        direction = OpenFinanceDirection.CREDIT,
                    ),
                    OpenFinanceTransaction(
                        externalId = "tx-old-backfill",
                        accountId = "acc-nu-bank",
                        itemId = "item-nu",
                        institutionName = "Nubank",
                        accountType = OpenFinanceAccountType.BANK,
                        date = LocalDate(2026, 11, 10),
                        description = "Compra Antiga",
                        amountCents = 9_900L,
                        direction = OpenFinanceDirection.DEBIT,
                    ),
                )
            assertTrue(service.syncNow(forceRefreshUpstream = false, fullHistory = false, silent = true))
            assertEquals(1, capturedBatches.size)
            val events = capturedBatches.single()
            assertEquals(
                setOf(
                    OpenFinanceActivityEventKind.EXPENSE,
                    OpenFinanceActivityEventKind.TRANSFER_OUT,
                    OpenFinanceActivityEventKind.INCOME,
                    OpenFinanceActivityEventKind.REFUND,
                    OpenFinanceActivityEventKind.BALANCE_INCREASE,
                ),
                events.map { it.kind }.toSet(),
            )
            // Income on Nubank attaches updated balance and suppresses redundant BALANCE_INCREASE on Nubank
            val incomeEvent = events.first { it.kind == OpenFinanceActivityEventKind.INCOME }
            assertEquals(50_000L, incomeEvent.amountCents)
            assertEquals(150_000L, incomeEvent.newBalanceCents)
            // Pure balance jump on Itaú (+R$ 350,00) emits BALANCE_INCREASE
            val balanceEvent = events.first { it.kind == OpenFinanceActivityEventKind.BALANCE_INCREASE }
            assertEquals("Itaú", balanceEvent.institutionName)
            assertEquals(35_000L, balanceEvent.amountCents)
            assertEquals(235_000L, balanceEvent.newBalanceCents)
            // Old transaction (> 7 days) must NOT notify
            assertFalse(events.any { it.id.contains("tx-old-backfill") })

            // 3) Re-syncing identical state emits ZERO duplicate notifications
            assertTrue(service.syncNow(forceRefreshUpstream = false, fullHistory = false, silent = true))
            assertEquals(1, capturedBatches.size)

            // 4) Full rebuild emits ZERO notifications
            assertTrue(service.rebuildLedgerFromOpenFinance())
            assertEquals(1, capturedBatches.size)

            // 5) Throttled triggerUpstreamRefresh fires once and throttles immediate repeats
            val beforeTrigger = refreshCalls
            assertTrue(service.triggerUpstreamRefresh(minIntervalSeconds = 90L))
            assertEquals(beforeTrigger + 2, refreshCalls)
            assertFalse(service.triggerUpstreamRefresh(minIntervalSeconds = 90L))
            clockSeconds += 100L
            assertTrue(service.triggerUpstreamRefresh(minIntervalSeconds = 90L))
            assertEquals(beforeTrigger + 4, refreshCalls)
        }

    @Test
    fun structuredCreditMetadataUnifiesGluedItauInstallmentsAndCalibratesBillForecastMonths() =
        runTest {
            val itauCardAcc =
                OpenFinanceAccount(
                    id = "acc-itau-luiza",
                    itemId = "item-itau",
                    institutionName = "Itaú",
                    name = "Luiza",
                    number = "3159",
                    type = OpenFinanceAccountType.CREDIT,
                    mappedCreditCardId = "card-itau-luiza",
                    creditClosingDay = 28,
                    creditDueDay = 5,
                )
            val caixaCardAcc =
                OpenFinanceAccount(
                    id = "acc-caixa",
                    itemId = "item-caixa",
                    institutionName = "Caixa",
                    name = "Caixa Elo",
                    number = "8727",
                    type = OpenFinanceAccountType.CREDIT,
                    mappedCreditCardId = "card-caixa",
                    creditClosingDay = 21,
                    creditDueDay = 1,
                )
            val bills =
                listOf(
                    OpenFinanceCreditBill(
                        id = "bill-itau-dec",
                        accountId = itauCardAcc.id,
                        dueDate = LocalDate(2026, 12, 5),
                        closingDate = LocalDate(2026, 11, 28),
                        totalAmountCents = 19_324L,
                    ),
                    OpenFinanceCreditBill(
                        id = "bill-caixa-dec",
                        accountId = caixaCardAcc.id,
                        dueDate = LocalDate(2026, 12, 1),
                        closingDate = LocalDate(2026, 11, 21),
                        totalAmountCents = 6_900L,
                    ),
                )
            val cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.CUSTOM_DAY, customDay = 28)
            val txs =
                listOf(
                    // Itaú Luiza: 01/21 posted in Dec bill + 02/21 pending for Jan 2027 with glued digits & truncated text
                    OpenFinanceTransaction(
                        externalId = "itau-ml-1",
                        accountId = itauCardAcc.id,
                        itemId = itauCardAcc.itemId,
                        institutionName = "Itaú",
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 11, 28),
                        description = "Magazine Luiza 13401/21",
                        amountCents = 18_519L,
                        direction = OpenFinanceDirection.DEBIT,
                        status = "POSTED",
                        installmentNumber = 1,
                        totalInstallments = 21,
                        purchaseDate = LocalDate(2026, 11, 20),
                        billId = "bill-itau-dec",
                        billForecastMonth = YearMonth(2026, 12),
                        paymentType = "INSTALLMENT",
                        payeeMcc = 5311,
                    ),
                    OpenFinanceTransaction(
                        externalId = "itau-ml-2",
                        accountId = itauCardAcc.id,
                        itemId = itauCardAcc.itemId,
                        institutionName = "Itaú",
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 12, 28),
                        description = "Magazine Luiza 134802/21",
                        amountCents = 18_519L,
                        direction = OpenFinanceDirection.DEBIT,
                        status = "PENDING",
                        installmentNumber = 2,
                        totalInstallments = 21,
                        purchaseDate = LocalDate(2026, 11, 20),
                        billForecastMonth = YearMonth(2027, 1),
                        paymentType = "INSTALLMENT",
                        payeeMcc = 5311,
                    ),
                    // Itaú Luiza annual fee: 01/12 (R$ 8,05) posted in Dec + 02/12 (R$ 7,99) pending for Jan 2027
                    OpenFinanceTransaction(
                        externalId = "itau-fee-1",
                        accountId = itauCardAcc.id,
                        itemId = itauCardAcc.itemId,
                        institutionName = "Itaú",
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 11, 28),
                        description = "Anuidade Diferenci01/12",
                        amountCents = 805L,
                        direction = OpenFinanceDirection.DEBIT,
                        status = "POSTED",
                        installmentNumber = 1,
                        totalInstallments = 12,
                        purchaseDate = LocalDate(2026, 11, 28),
                        billId = "bill-itau-dec",
                        billForecastMonth = YearMonth(2026, 12),
                        paymentType = "INSTALLMENT",
                        feeType = "ANNUAL_FEE",
                    ),
                    OpenFinanceTransaction(
                        externalId = "itau-fee-2",
                        accountId = itauCardAcc.id,
                        itemId = itauCardAcc.itemId,
                        institutionName = "Itaú",
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 12, 28),
                        description = "Anuidade Diferenci02/12",
                        amountCents = 799L,
                        direction = OpenFinanceDirection.DEBIT,
                        status = "PENDING",
                        installmentNumber = 2,
                        totalInstallments = 12,
                        purchaseDate = LocalDate(2026, 12, 28),
                        billForecastMonth = YearMonth(2027, 1),
                        paymentType = "INSTALLMENT",
                        feeType = "ANNUAL_FEE",
                    ),
                    // Caixa Elo: billForecastDate reports closing month (2026-11 -> due 2026-12-01, +1 offset)
                    OpenFinanceTransaction(
                        externalId = "caixa-fee-3",
                        accountId = caixaCardAcc.id,
                        itemId = caixaCardAcc.itemId,
                        institutionName = "Caixa",
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 11, 23),
                        description = "ANUIDADE NAC DIFERENCIADA",
                        amountCents = 6_900L,
                        direction = OpenFinanceDirection.DEBIT,
                        status = "POSTED",
                        installmentNumber = 3,
                        totalInstallments = 12,
                        purchaseDate = LocalDate(2026, 11, 20),
                        billId = "bill-caixa-dec",
                        billForecastMonth = YearMonth(2026, 11),
                        paymentType = "INSTALLMENT",
                        feeType = "ANNUAL_FEE",
                    ),
                )

            val offsets =
                OpenFinanceTransactionMapper.calibrateForecastOffsetsByAccount(
                    transactions = txs,
                    creditBillsByAccount = bills.groupBy { it.accountId },
                )
            assertEquals(0, offsets[itauCardAcc.id])
            assertEquals(1, offsets[caixaCardAcc.id])

            val categories = com.samluiz.gyst.domain.usecase.DefaultCategoryCatalog.missingRecommendedCategories(emptyList(), "pt")
            val detected =
                OpenFinanceTransactionMapper.detectStructuredInstallments(
                    transactions = txs.filter { it.accountId == itauCardAcc.id },
                    existingPlans = emptyList(),
                    accountsById = mapOf(itauCardAcc.id to itauCardAcc),
                    fallbackCategoryId = "cat_outros",
                    currentMonth = YearMonth(2026, 12),
                    categories = categories,
                    creditBills = bills,
                    cycleConfig = cycleConfig,
                )

            // Strictly 2 unique plans (193.18 / month = 185.19 + 7.99), never 4 duplicated plans!
            assertEquals(2, detected.size)
            val magalu = detected.single { it.totalInstallments == 21 }
            val anuidade = detected.single { it.totalInstallments == 12 }
            assertEquals(18_519L, magalu.monthlyAmountCents)
            assertEquals(YearMonth(2026, 12), magalu.startYearMonth)
            assertEquals("cat_compras", magalu.categoryId)
            assertFalse(magalu.name.contains("/21"))
            assertEquals(799L, anuidade.monthlyAmountCents)
            assertEquals(YearMonth(2026, 12), anuidade.startYearMonth)
            assertFalse(anuidade.name.contains("/12"))
            assertTrue(!magalu.installmentGroupKey.isNullOrBlank())
            assertTrue(!anuidade.installmentGroupKey.isNullOrBlank())
        }

    @Test
    fun laggedCreditCardBillsStillAllowCurrentOpenCyclePendingTransactions() {
        val mpCard =
            OpenFinanceAccount(
                id = "acc-mp-card",
                itemId = "item-mp",
                institutionName = "Mercado Pago",
                name = "Mercado Pago",
                number = "2941",
                type = OpenFinanceAccountType.CREDIT,
                creditDueDay = 4,
            )
        // Mercado Pago's /bills lags 1 month behind (latest bill still Nov 4 while today is Dec 2 and Jan 4 is open)
        val bills =
            listOf(
                OpenFinanceCreditBill(
                    id = "bill-nov",
                    accountId = "acc-mp-card",
                    dueDate = LocalDate(2026, 11, 4),
                    closingDate = LocalDate(2026, 10, 29),
                    totalAmountCents = 0L,
                ),
            )
        val today = LocalDate(2026, 12, 2)
        val openJanPurchase =
            OpenFinanceTransaction(
                externalId = "mp-yt",
                accountId = "acc-mp-card",
                itemId = "item-mp",
                institutionName = "Mercado Pago",
                accountType = OpenFinanceAccountType.CREDIT,
                date = LocalDate(2026, 11, 30),
                description = "Google YouTube",
                amountCents = 5_390L,
                direction = OpenFinanceDirection.DEBIT,
                status = "PENDING",
                billForecastMonth = YearMonth(2027, 1),
            )
        val openJanInstallment =
            OpenFinanceTransaction(
                externalId = "mp-evo-2",
                accountId = "acc-mp-card",
                itemId = "item-mp",
                institutionName = "Mercado Pago",
                accountType = OpenFinanceAccountType.CREDIT,
                date = LocalDate(2026, 12, 25),
                description = "EVO*Animais e Cia",
                amountCents = 67_245L,
                direction = OpenFinanceDirection.DEBIT,
                status = "PENDING",
                billForecastMonth = YearMonth(2027, 1),
                installmentNumber = 2,
                totalInstallments = 2,
            )
        val futureFebInstallment =
            openJanInstallment.copy(
                externalId = "mp-feb",
                date = LocalDate(2027, 1, 25),
                billForecastMonth = YearMonth(2027, 2),
            )

        assertTrue(OpenFinanceTransactionMapper.isEligibleForLedger(openJanPurchase, mpCard, bills, today))
        assertTrue(OpenFinanceTransactionMapper.isEligibleForLedger(openJanInstallment, mpCard, bills, today))
        assertFalse(OpenFinanceTransactionMapper.isEligibleForLedger(futureFebInstallment, mpCard, bills, today))
    }

    @Test
    fun openFinanceSyncShrinksAndAutoReconcilesCardBillPartialAndCardPlannedExpenses() =
        runTest {
            val outrosCat = Category(id = "cat_outros", name = "Outros", type = CategoryType.VARIABLE)
            val catRepo = InMemoryCategoryRepository(listOf(outrosCat))
            val cardCaixa = CreditCard(id = "card-caixa", name = "Caixa Elo", closingDay = 23, dueDay = 1, active = true)
            val cardRepo = InMemoryCreditCardRepository(listOf(cardCaixa))
            val plannedRepo = InMemoryPlannedExpenseRepository()
            val schedRepo = InMemoryScheduleRepository()
            val expRepo = InMemoryExpenseRepository()
            val incRepo = InMemoryIncomeRepository()
            val ofRepo = InMemoryOpenFinanceRepository()
            val settings = InMemorySettingsRepository()
            val secretStore = InMemorySecretStore()

            // User entered an open-bill partial of R$ 1.850,00 for Caixa Elo (Jan 2027)
            // plus an extra card-linked planned purchase ("Seguro Carro" R$ 450,00).
            val partial =
                PlannedExpense(
                    id = "plan-partial-cx-jan",
                    name = "Parcial fatura • Caixa Elo",
                    amountCents = 185_000L,
                    dueDate = LocalDate(2027, 1, 1),
                    categoryId = outrosCat.id,
                    createdAt = Instant.parse("2026-12-07T12:00:00Z"),
                    creditCardId = cardCaixa.id,
                    isCardBillPartial = true,
                )
            val plannedItem =
                PlannedExpense(
                    id = "plan-seguro-cx-jan",
                    name = "Seguro Carro",
                    amountCents = 45_000L,
                    dueDate = LocalDate(2027, 1, 1),
                    categoryId = outrosCat.id,
                    createdAt = Instant.parse("2026-12-07T12:00:00Z"),
                    creditCardId = cardCaixa.id,
                    isCardBillPartial = false,
                )
            plannedRepo.upsert(partial)
            plannedRepo.upsert(plannedItem)
            schedRepo.upsert(
                PaymentScheduleItem(
                    id = "sch-partial-cx-jan",
                    kind = ScheduleKind.PLANNED,
                    refId = partial.id,
                    categoryId = outrosCat.id,
                    dueDate = LocalDate(2027, 1, 1),
                    amountCents = 185_000L,
                    status = ScheduleStatus.DUE,
                ),
            )
            schedRepo.upsert(
                PaymentScheduleItem(
                    id = "sch-seguro-cx-jan",
                    kind = ScheduleKind.PLANNED,
                    refId = plannedItem.id,
                    categoryId = outrosCat.id,
                    dueDate = LocalDate(2027, 1, 1),
                    amountCents = 45_000L,
                    status = ScheduleStatus.DUE,
                ),
            )

            var currentBills =
                listOf(
                    OpenFinanceCreditBill(
                        id = "bill-cx-dec",
                        accountId = "acc-caixa",
                        dueDate = LocalDate(2026, 12, 1),
                        closingDate = LocalDate(2026, 11, 23),
                        totalAmountCents = 6_896L,
                    ),
                )
            var currentTxs =
                listOf(
                    OpenFinanceTransaction(
                        externalId = "cx-open-tx-1",
                        accountId = "acc-caixa",
                        itemId = "item-caixa",
                        institutionName = "Caixa",
                        accountType = OpenFinanceAccountType.CREDIT,
                        date = LocalDate(2026, 12, 8),
                        description = "Supermercado Central",
                        amountCents = 50_000L,
                        direction = OpenFinanceDirection.DEBIT,
                        status = "PENDING",
                    ),
                )
            var nowInstant = Instant.parse("2026-12-10T12:00:00Z")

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
                    ) = OpenFinanceItemInfo(itemId, "Caixa", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ) = listOf(
                        OpenFinanceAccount(
                            id = "acc-caixa",
                            itemId = item.itemId,
                            institutionName = "Caixa",
                            name = "Caixa Elo",
                            number = "8727",
                            type = OpenFinanceAccountType.CREDIT,
                            balanceCents = 636_194L,
                            creditLimitCents = 1_880_000L,
                            creditClosingDay = 23,
                            creditDueDay = 1,
                        ),
                    )

                    override suspend fun fetchCreditBills(
                        apiKey: String,
                        account: OpenFinanceAccount,
                    ) = currentBills

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ) = currentTxs
                }

            var nextId = 1
            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = catRepo,
                    creditCardRepository = cardRepo,
                    expenseRepository = expRepo,
                    incomeRepository = incRepo,
                    scheduleRepository = schedRepo,
                    plannedExpenseRepository = plannedRepo,
                    now = { nowInstant },
                    idFactory = { prefix -> "${prefix}_${nextId++}" },
                )
            assertTrue(
                service.saveConfigAndDiscoverAccounts(
                    "cid",
                    "csec",
                    listOf("item-caixa"),
                    autoImportWithoutReview = true,
                    liveAutoSyncEnabled = false,
                ),
            )

            // Sync 1: one open PENDING purchase of R$ 500 arrives before closing -> partial shrinks from 1850 to 1350
            assertTrue(service.syncNow())
            val shrunkSched = schedRepo.findById("sch-partial-cx-jan")!!
            assertEquals(ScheduleStatus.DUE, shrunkSched.status)
            assertEquals(135_000L, shrunkSched.amountCents)
            assertEquals(ScheduleStatus.DUE, schedRepo.findById("sch-seguro-cx-jan")?.status)

            // Sync 2: Caixa closes the Jan 2027 bill in /bills + posts "Seguro Carro" -> both partial & planned reconcile PAID
            nowInstant = Instant.parse("2026-12-24T12:00:00Z")
            currentBills =
                currentBills +
                OpenFinanceCreditBill(
                    id = "bill-cx-jan",
                    accountId = "acc-caixa",
                    dueDate = LocalDate(2027, 1, 1),
                    closingDate = LocalDate(2026, 12, 23),
                    totalAmountCents = 192_000L,
                )
            currentTxs =
                currentTxs +
                OpenFinanceTransaction(
                    externalId = "cx-jan-seguro",
                    accountId = "acc-caixa",
                    itemId = "item-caixa",
                    institutionName = "Caixa",
                    accountType = OpenFinanceAccountType.CREDIT,
                    date = LocalDate(2026, 12, 15),
                    description = "SEGURO CARRO PORTO",
                    amountCents = 45_000L,
                    direction = OpenFinanceDirection.DEBIT,
                    status = "POSTED",
                    billId = "bill-cx-jan",
                )

            assertTrue(service.syncNow())
            assertEquals(ScheduleStatus.PAID, schedRepo.findById("sch-partial-cx-jan")?.status)
            assertFalse(plannedRepo.findById("plan-partial-cx-jan")!!.active)
            assertEquals(ScheduleStatus.PAID, schedRepo.findById("sch-seguro-cx-jan")?.status)
        }

    @Test
    fun renamedOpenFinanceSubscriptionIsNotDuplicatedOnSubsequentSync() =
        runTest {
            val moradiaCat = Category(id = "cat_moradia", name = "Moradia", type = CategoryType.ESSENTIAL)
            val catRepo = InMemoryCategoryRepository(listOf(moradiaCat))
            val subRepo = InMemorySubscriptionRepository()
            val instRepo = InMemoryInstallmentRepository()
            val schedRepo = InMemoryScheduleRepository()
            val expRepo = InMemoryExpenseRepository()
            val incRepo = InMemoryIncomeRepository()
            val ofRepo = InMemoryOpenFinanceRepository()
            val settings = InMemorySettingsRepository()
            val secretStore = InMemorySecretStore()

            // Existing user-renamed subscription ("Aluguel (Pais)") alongside an auto-recreated
            // raw bank subscription ("Renascer Administradora e Corretora de Imoveis") from prior bug.
            val userRenamed =
                Subscription(
                    id = "sub-user-rent",
                    name = "Aluguel (Pais)",
                    amountCents = 55_195L,
                    billingDay = 27,
                    categoryId = "cat_moradia",
                    active = true,
                    startYearMonth = YearMonth(2026, 12),
                    matchKeyword = null,
                )
            val duplicatedBank =
                Subscription(
                    id = "sub-bank-renascer",
                    name = "Renascer Administradora e Corretora de Imoveis",
                    amountCents = 55_195L,
                    billingDay = 28,
                    categoryId = "cat_moradia",
                    active = true,
                    startYearMonth = YearMonth(2026, 12),
                )
            subRepo.upsert(userRenamed)
            subRepo.upsert(duplicatedBank)

            val provider =
                object : OpenFinanceProvider {
                    override val id: OpenFinanceProviderId = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ): String = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ): OpenFinanceItemInfo = OpenFinanceItemInfo(itemId, "Itaú", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ): List<OpenFinanceAccount> =
                        listOf(
                            OpenFinanceAccount(
                                id = "acc-itau",
                                itemId = item.itemId,
                                institutionName = "Itaú",
                                name = "itau",
                                type = OpenFinanceAccountType.BANK,
                            ),
                        )

                    override suspend fun fetchTransactions(
                        apiKey: String,
                        account: OpenFinanceAccount,
                        fromDate: LocalDate?,
                        toDate: LocalDate,
                    ): List<OpenFinanceTransaction> =
                        listOf(
                            OpenFinanceTransaction(
                                externalId = "tx-renascer-oct",
                                accountId = account.id,
                                itemId = account.itemId,
                                institutionName = "Itaú",
                                accountType = OpenFinanceAccountType.BANK,
                                date = LocalDate(2026, 10, 28),
                                description = "Pagamento de boleto RENASCER ADMINISTRADORA E CORRETORA DE IMOVEIS LTD",
                                amountCents = 55_195L,
                                direction = OpenFinanceDirection.DEBIT,
                            ),
                            OpenFinanceTransaction(
                                externalId = "tx-renascer-nov",
                                accountId = account.id,
                                itemId = account.itemId,
                                institutionName = "Itaú",
                                accountType = OpenFinanceAccountType.BANK,
                                date = LocalDate(2026, 11, 27),
                                description = "Pagamento de boleto RENASCER ADMINISTRADORA E CORRETORA DE IMOVEIS LTD",
                                amountCents = 55_195L,
                                direction = OpenFinanceDirection.DEBIT,
                            ),
                        )
                }

            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = catRepo,
                    creditCardRepository = InMemoryCreditCardRepository(emptyList()),
                    expenseRepository = expRepo,
                    incomeRepository = incRepo,
                    scheduleRepository = schedRepo,
                    subscriptionRepository = subRepo,
                    installmentRepository = instRepo,
                    upsertSubscriptionUseCase = UpsertSubscriptionUseCase(subRepo, schedRepo),
                    now = { Instant.parse("2026-12-02T15:00:00Z") },
                )
            service.saveConfigAndDiscoverAccounts(
                clientId = "cid",
                clientSecret = "csec",
                itemIds = listOf("item-itau"),
                autoImportWithoutReview = true,
                liveAutoSyncEnabled = false,
            )
            service.syncNow(forceRefreshUpstream = true)

            val activeSubs = subRepo.listActive()
            assertEquals(1, activeSubs.size)
            assertEquals("Aluguel (Pais)", activeSubs.single().name)
            assertTrue(activeSubs.single().matchKeyword.orEmpty().contains("Renascer", ignoreCase = true))
        }

    @Test
    fun renamedInstallmentPlanPropagatesFriendlyNameAndCategoryToSyncedChargesAndResyncDoesNotOverwrite() =
        runTest {
            val settings = InMemorySettingsRepository()
            val secretStore = InMemorySecretStore()
            val ofRepo = InMemoryOpenFinanceRepository()
            val catRepo =
                InMemoryCategoryRepository(
                    listOf(
                        Category("cat-outros", "Outros", CategoryType.VARIABLE),
                        Category("cat-compras", "Compras", CategoryType.VARIABLE),
                        Category("cat-tecnologia", "Tecnologia", CategoryType.VARIABLE),
                    ),
                )
            val cardRepo =
                InMemoryCreditCardRepository(
                    listOf(
                        CreditCard(id = "card-luiza", name = "Luiza Card", closingDay = 25, dueDay = 5, active = true),
                    ),
                )
            val expRepo = InMemoryExpenseRepository()
            val incRepo = InMemoryIncomeRepository()
            val subRepo = InMemorySubscriptionRepository()
            val instRepo = InMemoryInstallmentRepository()
            val schedRepo = InMemoryScheduleRepository()

            val plan =
                InstallmentPlan(
                    id = "inst-celular",
                    name = "Celular",
                    totalInstallments = 21,
                    totalAmountCents = 315_000L,
                    monthlyAmountCents = 15_000L,
                    startYearMonth = YearMonth(2026, 2),
                    endYearMonth = YearMonth(2027, 10),
                    categoryId = "cat-tecnologia",
                    active = true,
                    creditCardId = "card-luiza",
                )
            instRepo.upsert(plan)
            val groupKey =
                OpenFinanceTransactionMapper.buildInstallmentGroupKey(
                    cardScope = "card-luiza",
                    purchaseDate = LocalDate(2026, 1, 10),
                    totalInstallments = 21,
                )
            ofRepo.upsertEntityMetadata(
                OpenFinanceEntityMetadata(
                    entityKind = OpenFinanceEntityKind.INSTALLMENT,
                    entityId = plan.id,
                    descriptionRaw = "MAGALU*LOJA 03/21",
                    merchantName = "Magazine Luiza",
                    cardLastDigits = "1234",
                    installmentNumber = 3,
                    totalInstallments = 21,
                    purchaseDate = LocalDate(2026, 1, 10),
                    installmentGroupKey = groupKey,
                    syncedAtIso = "2026-04-01T12:00:00Z",
                ),
            )

            val provider =
                object : OpenFinanceProvider {
                    override val id: OpenFinanceProviderId = OpenFinanceProviderId.PLUGGY

                    override suspend fun authenticate(
                        clientId: String,
                        clientSecret: String,
                    ): String = "key"

                    override suspend fun fetchItem(
                        apiKey: String,
                        itemId: String,
                    ): OpenFinanceItemInfo = OpenFinanceItemInfo(itemId, "Itaú", "UPDATED")

                    override suspend fun fetchAccounts(
                        apiKey: String,
                        item: OpenFinanceItemInfo,
                    ): List<OpenFinanceAccount> =
                        listOf(
                            OpenFinanceAccount(
                                id = "acc-luiza",
                                itemId = item.itemId,
                                institutionName = "Itaú",
                                name = "Luiza Card",
                                number = "1234",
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
                    ): List<OpenFinanceTransaction> =
                        listOf(
                            OpenFinanceTransaction(
                                externalId = "tx-magalu-04-21",
                                accountId = account.id,
                                itemId = account.itemId,
                                institutionName = "Itaú",
                                accountType = OpenFinanceAccountType.CREDIT,
                                date = LocalDate(2026, 5, 5),
                                purchaseDate = LocalDate(2026, 1, 10),
                                description = "MAGALU*LOJA 04/21",
                                descriptionRaw = "MAGALU*LOJA 04/21",
                                merchantName = "Magazine Luiza",
                                amountCents = 15_000L,
                                direction = OpenFinanceDirection.DEBIT,
                                installmentNumber = 4,
                                totalInstallments = 21,
                                cardLastDigits = "1234",
                                providerCategory = "Shopping",
                            ),
                        )
                }

            val service =
                DefaultOpenFinanceSyncService(
                    provider = provider,
                    secretStore = secretStore,
                    settingsRepository = settings,
                    openFinanceRepository = ofRepo,
                    categoryRepository = catRepo,
                    creditCardRepository = cardRepo,
                    expenseRepository = expRepo,
                    incomeRepository = incRepo,
                    scheduleRepository = schedRepo,
                    subscriptionRepository = subRepo,
                    installmentRepository = instRepo,
                    createInstallmentPlanUseCase = CreateInstallmentPlanUseCase(instRepo, schedRepo),
                    now = { Instant.parse("2026-05-06T12:00:00Z") },
                )
            service.saveConfigAndDiscoverAccounts(
                clientId = "cid",
                clientSecret = "csec",
                itemIds = listOf("item-itau"),
                autoImportWithoutReview = true,
                liveAutoSyncEnabled = false,
            )

            assertTrue(service.syncNow(forceRefreshUpstream = false))
            val importedAfterFirstSync = expRepo.listAll()
            assertEquals(1, importedAfterFirstSync.size)
            val exp1 = importedAfterFirstSync.single()
            assertEquals("Celular (4/21)", exp1.note)
            assertEquals("cat-tecnologia", exp1.categoryId)
            assertEquals("card-luiza", exp1.creditCardId)
            assertEquals(1, instRepo.listActive().size)
            assertEquals("Celular", instRepo.listActive().single().name)
            val expMeta = ofRepo.findEntityMetadata(OpenFinanceEntityKind.EXPENSE, exp1.id)
            assertEquals("MAGALU*LOJA 04/21", expMeta?.descriptionRaw)

            // Re-sync must not overwrite the friendly name/category or create duplicates.
            assertTrue(service.syncNow(forceRefreshUpstream = false))
            val importedAfterResync = expRepo.listAll()
            assertEquals(1, importedAfterResync.size)
            val exp2 = importedAfterResync.single()
            assertEquals(exp1.id, exp2.id)
            assertEquals("Celular (4/21)", exp2.note)
            assertEquals("cat-tecnologia", exp2.categoryId)
            assertEquals(1, instRepo.listActive().size)
        }

    @Test
    fun renamedInstallmentPlanViaMetadataTextFallbackPropagatesNameWhenPurchaseDateMissing() {
        val categories =
            listOf(
                Category("cat-outros", "Outros", CategoryType.VARIABLE),
                Category("cat-tecnologia", "Tecnologia", CategoryType.VARIABLE),
            )
        val account =
            OpenFinanceAccount(
                id = "acc-card",
                itemId = "item-1",
                institutionName = "Nubank",
                name = "Nubank Card",
                type = OpenFinanceAccountType.CREDIT,
                mappedCreditCardId = "card-nu",
                creditClosingDay = 25,
                creditDueDay = 5,
            )
        val plan =
            InstallmentPlan(
                id = "inst-nb",
                name = "Notebook",
                totalInstallments = 12,
                totalAmountCents = 480_000L,
                monthlyAmountCents = 40_000L,
                startYearMonth = YearMonth(2026, 4),
                endYearMonth = YearMonth(2027, 3),
                categoryId = "cat-tecnologia",
                active = true,
                creditCardId = "card-nu",
            )
        val planMeta =
            mapOf(
                "${OpenFinanceEntityKind.INSTALLMENT.name}:${plan.id}" to
                    OpenFinanceEntityMetadata(
                        entityKind = OpenFinanceEntityKind.INSTALLMENT,
                        entityId = plan.id,
                        descriptionRaw = "LOJA XYZ 01/12",
                        installmentNumber = 1,
                        totalInstallments = 12,
                    ),
            )
        val tx =
            OpenFinanceTransaction(
                externalId = "tx-xyz-02-12",
                accountId = account.id,
                itemId = account.itemId,
                institutionName = account.institutionName,
                accountType = OpenFinanceAccountType.CREDIT,
                date = LocalDate(2026, 5, 5),
                description = "LOJA XYZ 02/12",
                descriptionRaw = "LOJA XYZ 02/12",
                amountCents = 40_000L,
                direction = OpenFinanceDirection.DEBIT,
                installmentNumber = 2,
                totalInstallments = 12,
            )

        val items =
            OpenFinanceTransactionMapper.buildReviewItems(
                transactions = listOf(tx),
                accountsById = mapOf(account.id to account),
                alreadyImportedExternalIds = emptySet(),
                existingExpenses = emptyList(),
                existingIncomes = emptyList(),
                categories = categories,
                hasConnectedCreditCard = true,
                today = LocalDate(2026, 5, 6),
                existingInstallments = listOf(plan),
                existingPlanMetadata = planMeta,
            )

        assertEquals(1, items.size)
        val item = items.single()
        assertEquals("Notebook (2/12)", item.transaction.description)
        assertEquals("LOJA XYZ 02/12", item.transaction.descriptionRaw)
        assertEquals("cat-tecnologia", item.categoryId)
    }

    @Test
    fun manualInstallmentPlanAdoptsBankPurchaseInsteadOfBeingTrackedTwice() =
        runTest {
            val fixture = ManualInstallmentSyncFixture()
            fixture.createManualPlans()

            assertTrue(fixture.sync())

            fixture.assertOnlyManualPlansRemain()
        }

    @Test
    fun alreadyDuplicatedInstallmentPlanIsMergedIntoManualPlanAndStaysMergedOnResync() =
        runTest {
            val fixture = ManualInstallmentSyncFixture()
            assertTrue(fixture.sync())
            assertEquals(2, fixture.instRepo.listActive().size)
            fixture.createManualPlans()

            assertTrue(fixture.sync())
            fixture.assertOnlyManualPlansRemain()

            assertTrue(fixture.sync())
            fixture.assertOnlyManualPlansRemain()
        }

    @Test
    fun failedSyncLeavesManualAndBankInstallmentPlansUntouched() =
        runTest {
            val fixture = ManualInstallmentSyncFixture()
            assertTrue(fixture.sync())
            fixture.createManualPlans()
            val before = fixture.instRepo.list()

            fixture.failTransactions = true
            assertFalse(fixture.sync())

            assertEquals(before, fixture.instRepo.list())
        }
}

private class ManualInstallmentSyncFixture {
    val instRepo = InMemoryInstallmentRepository()
    private val schedRepo = InMemoryScheduleRepository()
    private val expRepo = InMemoryExpenseRepository()
    private val createPlan = CreateInstallmentPlanUseCase(instRepo, schedRepo)
    private var configured = false
    var failTransactions = false

    private val provider =
        object : OpenFinanceProvider {
            override val id: OpenFinanceProviderId = OpenFinanceProviderId.PLUGGY

            override suspend fun authenticate(
                clientId: String,
                clientSecret: String,
            ): String = "key"

            override suspend fun fetchItem(
                apiKey: String,
                itemId: String,
            ): OpenFinanceItemInfo = OpenFinanceItemInfo(itemId, "Caixa", "UPDATED")

            override suspend fun fetchAccounts(
                apiKey: String,
                item: OpenFinanceItemInfo,
            ): List<OpenFinanceAccount> =
                listOf(
                    OpenFinanceAccount(
                        id = "acc-caixa",
                        itemId = item.itemId,
                        institutionName = "Caixa",
                        name = "Caixa Elo",
                        number = "4321",
                        type = OpenFinanceAccountType.CREDIT,
                        creditClosingDay = 23,
                        creditDueDay = 1,
                    ),
                )

            override suspend fun fetchTransactions(
                apiKey: String,
                account: OpenFinanceAccount,
                fromDate: LocalDate?,
                toDate: LocalDate,
            ): List<OpenFinanceTransaction> {
                if (failTransactions) throw OpenFinanceProviderException(OpenFinanceErrorCode.NETWORK, "HTTP 503")
                return listOf(
                    charge(account, "tx-stay", "STAYHUB PLATAFORMA DIGITAL", 72_000L, total = 3),
                    charge(account, "tx-flight", "AEREA LINHAS KSTM", 69_937L, total = 6),
                )
            }
        }

    private val service =
        DefaultOpenFinanceSyncService(
            provider = provider,
            secretStore = InMemorySecretStore(),
            settingsRepository = InMemorySettingsRepository(),
            openFinanceRepository = InMemoryOpenFinanceRepository(),
            categoryRepository =
                InMemoryCategoryRepository(
                    listOf(
                        Category("cat-outros", "Outros", CategoryType.VARIABLE),
                        Category("cat-viagem", "Viagem", CategoryType.VARIABLE),
                    ),
                ),
            creditCardRepository =
                InMemoryCreditCardRepository(
                    listOf(CreditCard(id = "card-caixa", name = "Caixa Elo", closingDay = 23, dueDay = 1, active = true)),
                ),
            expenseRepository = expRepo,
            incomeRepository = InMemoryIncomeRepository(),
            scheduleRepository = schedRepo,
            subscriptionRepository = InMemorySubscriptionRepository(),
            installmentRepository = instRepo,
            createInstallmentPlanUseCase = createPlan,
            now = { Instant.parse("2026-12-27T12:00:00Z") },
        )

    suspend fun sync(): Boolean {
        if (!configured) {
            service.saveConfigAndDiscoverAccounts(
                clientId = "cid",
                clientSecret = "csec",
                itemIds = listOf("item-caixa"),
                autoImportWithoutReview = true,
                liveAutoSyncEnabled = false,
            )
            configured = true
        }
        return service.syncNow(forceRefreshUpstream = false)
    }

    suspend fun createManualPlans() {
        createPlan(manualPlan("manual-stay", "Stayhub RJ", 72_000L, total = 3))
        createPlan(manualPlan("manual-flight", "Passagens RJ", 69_937L, total = 6))
    }

    suspend fun assertOnlyManualPlansRemain() {
        assertEquals(setOf("Stayhub RJ", "Passagens RJ"), instRepo.listActive().map { it.name }.toSet())
        assertEquals(
            setOf("Stayhub RJ (1/3)", "Passagens RJ (1/6)"),
            expRepo.listAll().map { it.note }.toSet(),
        )
        assertTrue(expRepo.listAll().all { it.categoryId == "cat-viagem" })
        // January is already on the bill, so only the remaining months may still be pending.
        assertEquals(0L, schedRepo.commitmentsForMonth(YearMonth(2027, 1)))
        assertEquals(141_937L, schedRepo.commitmentsForMonth(YearMonth(2027, 2)))
        assertEquals(141_937L, schedRepo.commitmentsForMonth(YearMonth(2027, 3)))
        assertEquals(69_937L, schedRepo.commitmentsForMonth(YearMonth(2027, 4)))
    }

    private fun charge(
        account: OpenFinanceAccount,
        externalId: String,
        description: String,
        amountCents: Long,
        total: Int,
    ) = OpenFinanceTransaction(
        externalId = externalId,
        accountId = account.id,
        itemId = account.itemId,
        institutionName = "Caixa",
        accountType = OpenFinanceAccountType.CREDIT,
        date = LocalDate(2026, 12, 10),
        purchaseDate = LocalDate(2026, 12, 10),
        description = description,
        descriptionRaw = description,
        amountCents = amountCents,
        direction = OpenFinanceDirection.DEBIT,
        installmentNumber = 1,
        totalInstallments = total,
        cardLastDigits = "4321",
    )

    private fun manualPlan(
        id: String,
        name: String,
        amountCents: Long,
        total: Int,
    ) = InstallmentPlan(
        id = id,
        name = name,
        totalInstallments = total,
        totalAmountCents = amountCents * total,
        monthlyAmountCents = amountCents,
        startYearMonth = YearMonth(2027, 1),
        endYearMonth = YearMonth(2027, total),
        categoryId = "cat-viagem",
        active = true,
        creditCardId = "card-caixa",
    )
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
        fromDate: LocalDate?,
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

private class InMemorySubscriptionRepository : SubscriptionRepository {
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

private class InMemoryInstallmentRepository : InstallmentRepository {
    private val items = mutableListOf<InstallmentPlan>()

    override suspend fun upsert(plan: InstallmentPlan) {
        items.removeAll { it.id == plan.id }
        items += plan
    }

    override suspend fun deactivate(id: String) {
        val idx = items.indexOfFirst { it.id == id }
        if (idx >= 0) items[idx] = items[idx].copy(active = false)
    }

    override suspend fun list(): List<InstallmentPlan> = items.toList()

    override suspend fun listActive(): List<InstallmentPlan> = items.filter { it.active }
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
    initial: List<CreditCard>,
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

private class InMemoryScheduleRepository : ScheduleRepository {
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

private class InMemoryPlannedExpenseRepository : PlannedExpenseRepository {
    val stored = mutableListOf<PlannedExpense>()

    override suspend fun upsert(item: PlannedExpense) {
        stored.removeAll { it.id == item.id }
        stored += item
    }

    override suspend fun delete(id: String) {
        stored.removeAll { it.id == id }
    }

    override suspend fun findById(id: String): PlannedExpense? = stored.firstOrNull { it.id == id }

    override suspend fun list(): List<PlannedExpense> = stored.toList()

    override suspend fun listActive(): List<PlannedExpense> = stored.filter { it.active }
}
