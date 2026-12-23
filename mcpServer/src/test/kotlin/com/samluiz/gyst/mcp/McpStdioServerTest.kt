package com.samluiz.gyst.mcp

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.data.repository.DatabaseHolder
import com.samluiz.gyst.data.repository.SqlCategoryRepository
import com.samluiz.gyst.data.repository.SqlCreditCardRepository
import com.samluiz.gyst.data.repository.SqlDriverFactory
import com.samluiz.gyst.data.repository.SqlSettingsRepository
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.FinanceSettingKeys
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpStdioServerTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun createSeededTempDb(): java.nio.file.Path {
        val tempDb = Files.createTempFile("gyst-mcp-test-", ".db")
        val factory =
            object : SqlDriverFactory {
                override fun createDriver(): SqlDriver {
                    val driver = JdbcSqliteDriver("jdbc:sqlite:${tempDb.toAbsolutePath()}?foreign_keys=on")
                    GystDatabase.Schema.create(driver)
                    driver.execute(null, "PRAGMA user_version = ${GystDatabase.Schema.version}", 0)
                    return driver
                }
            }
        val holder = DatabaseHolder(factory)
        val categories = SqlCategoryRepository(holder)
        val cards = SqlCreditCardRepository(holder)
        runBlocking {
            categories.upsert(Category(id = "cat-food", name = "Alimentação", type = CategoryType.VARIABLE))
            categories.upsert(Category(id = "cat-home", name = "Moradia", type = CategoryType.FIXED))
            cards.upsert(CreditCard(id = "card-caixa", name = "Caixa Elo", closingDay = 21, dueDay = 5))
        }
        return tempDb
    }

    @Test
    fun mcpStdioHandshakeAndReadWriteRoundTrip() =
        runBlocking {
            val dbPath = createSeededTempDb()
            try {
                val server = McpStdioServer(GystMcpBackend.openFile(dbPath, readOnly = false))

                // 1. Initialize
                val initReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"gemini-test","version":"1.0"}}}""",
                    )
                assertNotNull(initReply)
                val initJson = json.parseToJsonElement(initReply).jsonObject
                assertEquals("gyst-mcp", initJson["result"]!!.jsonObject["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)

                // 2. Notification returns null
                assertNull(server.handleMessage("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))

                // 3. tools/list exposes read + write tools
                val listReply = server.handleMessage("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")!!
                val toolNames =
                    json.parseToJsonElement(listReply).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
                        .map { it.jsonObject["name"]!!.jsonPrimitive.content }
                assertTrue("get_monthly_summary" in toolNames)
                assertTrue("add_expense" in toolNames)
                assertTrue("add_income" in toolNames)

                // 4. Write income + expense
                val addIncReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"add_income","arguments":{"title":"Salário","amountCents":1000000,"date":"2026-12-05"}}}""",
                    )!!
                assertFalse(json.parseToJsonElement(addIncReply).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)

                val addExpReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"add_expense","arguments":{"title":"Padaria Central","amountCents":4590,"date":"2026-12-08","categoryName":"Alimentação","paymentMethod":"PIX"}}}""",
                    )!!
                assertFalse(json.parseToJsonElement(addExpReply).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)

                // 5. Read back monthly summary
                val summaryReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"get_monthly_summary","arguments":{"month":"2026-12"}}}""",
                    )!!
                val summaryText =
                    json.parseToJsonElement(summaryReply).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                        .jsonObject["text"]!!.jsonPrimitive.content
                val summaryPayload = json.parseToJsonElement(summaryText).jsonObject
                assertEquals(1_000_000L, summaryPayload["totalIncomeCents"]!!.jsonPrimitive.long)
                assertEquals(4_590L, summaryPayload["spentTotalCents"]!!.jsonPrimitive.long)
                assertEquals(995_410L, summaryPayload["remainingTotalCents"]!!.jsonPrimitive.long)

                // 6. Read back expenses
                val expensesReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"list_expenses","arguments":{"month":"2026-12","category":"aliment"}}}""",
                    )!!
                val expensesText =
                    json.parseToJsonElement(expensesReply).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                        .jsonObject["text"]!!.jsonPrimitive.content
                val expensesPayload = json.parseToJsonElement(expensesText).jsonObject
                assertEquals(1L, expensesPayload["count"]!!.jsonPrimitive.long)
                assertEquals(4_590L, expensesPayload["totalCents"]!!.jsonPrimitive.long)

                // 7. Dry-run add_expense does NOT persist
                val dryRunReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"add_expense","arguments":{"title":"Preview Only","amountCents":9999,"date":"2026-12-08","dryRun":true}}}""",
                    )!!
                val dryRunPayload =
                    json.parseToJsonElement(
                        json.parseToJsonElement(dryRunReply).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                            .jsonObject["text"]!!.jsonPrimitive.content,
                    ).jsonObject
                assertEquals("dry_run", dryRunPayload["status"]!!.jsonPrimitive.content)

                // 8. Set open-bill card partial & simulate replan
                val partialReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"set_card_bill_partial","arguments":{"creditCardId":"card-caixa","amountCents":636194,"dueDate":"2027-01-05","categoryName":"Moradia"}}}""",
                    )!!
                assertFalse(json.parseToJsonElement(partialReply).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)

                val replanReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"simulate_replan","arguments":{"month":"2026-12","extraExpenseCents":300000,"installments":6}}}""",
                    )!!
                val replanPayload =
                    json.parseToJsonElement(
                        json.parseToJsonElement(replanReply).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                            .jsonObject["text"]!!.jsonPrimitive.content,
                    ).jsonObject
                assertEquals(995_410L, replanPayload["currentMonthBaselineFreeCents"]!!.jsonPrimitive.long)
                assertEquals(945_410L, replanPayload["currentMonthSimulatedFreeCents"]!!.jsonPrimitive.long)

                // 9. Update & delete expense
                val createdId = expensesPayload["expenses"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content
                val updateReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"update_expense","arguments":{"id":"$createdId","amountCents":5000}}}""",
                    )!!
                assertFalse(json.parseToJsonElement(updateReply).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)

                val deleteReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"delete_expense","arguments":{"id":"$createdId"}}}""",
                    )!!
                assertFalse(json.parseToJsonElement(deleteReply).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)
            } finally {
                Files.deleteIfExists(dbPath)
            }
        }

    @Test
    fun readOnlyModeBlocksWriteTools() =
        runBlocking {
            val dbPath = createSeededTempDb()
            try {
                val server = McpStdioServer(GystMcpBackend.openFile(dbPath, readOnly = true))

                val listReply = server.handleMessage("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!
                val toolNames =
                    json.parseToJsonElement(listReply).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
                        .map { it.jsonObject["name"]!!.jsonPrimitive.content }
                assertTrue("get_monthly_summary" in toolNames)
                assertFalse("add_expense" in toolNames)
                assertFalse("add_income" in toolNames)

                val blockedReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"add_expense","arguments":{"title":"Test","amountCents":100,"date":"2026-12-08"}}}""",
                    )!!
                assertTrue(json.parseToJsonElement(blockedReply).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)
            } finally {
                Files.deleteIfExists(dbPath)
            }
        }

    @Test
    fun initializeNegotiatesSupportedProtocolVersionAndFallsBackToLatest() =
        runBlocking {
            val dbPath = createSeededTempDb()
            try {
                val server = McpStdioServer(GystMcpBackend.openFile(dbPath, readOnly = true))

                val reply2025 =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""",
                    )!!
                assertEquals(
                    "2025-03-26",
                    json.parseToJsonElement(reply2025).jsonObject["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
                )

                val replyUnknown =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":2,"method":"initialize","params":{"protocolVersion":"2099-01-01"}}""",
                    )!!
                assertEquals(
                    McpStdioServer.LATEST_PROTOCOL_VERSION,
                    json.parseToJsonElement(replyUnknown).jsonObject["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
                )
            } finally {
                Files.deleteIfExists(dbPath)
            }
        }

    @Test
    fun monthlySummaryHonorsPersistedFinancialCycleMode() =
        runBlocking {
            val dbPath = createSeededTempDb()
            try {
                val driver = JdbcSqliteDriver("jdbc:sqlite:${dbPath.toAbsolutePath()}")
                val holder = DatabaseHolder(object : SqlDriverFactory { override fun createDriver(): SqlDriver = driver })
                SqlSettingsRepository(holder).setString(
                    FinanceSettingKeys.CYCLE_MODE,
                    BudgetCycleMode.PENULTIMATE_BUSINESS_DAY.id,
                )
                driver.close()

                val server = McpStdioServer(GystMcpBackend.openFile(dbPath, readOnly = true))
                val reply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_monthly_summary","arguments":{"month":"2026-12"}}}""",
                    )!!
                val text =
                    json.parseToJsonElement(reply).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                        .jsonObject["text"]!!.jsonPrimitive.content
                val payload = json.parseToJsonElement(text).jsonObject
                assertEquals("2026-11-27", payload["cycleStartDate"]!!.jsonPrimitive.content)
                assertEquals("2026-12-29", payload["cycleEndDate"]!!.jsonPrimitive.content)
            } finally {
                Files.deleteIfExists(dbPath)
            }
        }

    @Test
    fun parityToolsListPendingBillsGoalsCapMarkPaidAndSubscriptions() =
        runBlocking {
            val dbPath = createSeededTempDb()
            try {
                val server = McpStdioServer(GystMcpBackend.openFile(dbPath, readOnly = false))

                // 1. Verify all 5 new tools are advertised
                val listReply = server.handleMessage("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!
                val toolNames =
                    json.parseToJsonElement(listReply).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
                        .map { it.jsonObject["name"]!!.jsonPrimitive.content }
                listOf(
                    "list_pending_bills",
                    "create_savings_goal",
                    "set_variable_budget_cap",
                    "mark_bill_paid",
                    "manage_subscription",
                ).forEach { expected ->
                    assertTrue(expected in toolNames, "Expected MCP tool $expected to be listed")
                }

                // 2. Create a planned expense so there is a DUE schedule item
                val planReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"add_planned_expense","arguments":{"name":"Internet Fibra","amountCents":12990,"dueDate":"2026-12-15","categoryName":"Moradia"}}}""",
                    )!!
                assertFalse(json.parseToJsonElement(planReply).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)

                // 3. list_pending_bills returns it
                val pendingReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_pending_bills","arguments":{"month":"2026-12"}}}""",
                    )!!
                val pendingPayload =
                    json.parseToJsonElement(
                        json.parseToJsonElement(pendingReply).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                            .jsonObject["text"]!!.jsonPrimitive.content,
                    ).jsonObject
                assertEquals(1L, pendingPayload["count"]!!.jsonPrimitive.long)
                assertEquals(12_990L, pendingPayload["totalCents"]!!.jsonPrimitive.long)
                val schedId =
                    pendingPayload["pendingBills"]!!.jsonArray[0].jsonObject["scheduleItemId"]!!.jsonPrimitive.content

                // 4. mark_bill_paid dry-run does not settle, real call settles
                val markDry =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"mark_bill_paid","arguments":{"scheduleItemId":"$schedId","dryRun":true}}}""",
                    )!!
                assertTrue(markDry.contains("dry_run"))

                val markReal =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"mark_bill_paid","arguments":{"scheduleItemId":"$schedId"}}}""",
                    )!!
                assertFalse(json.parseToJsonElement(markReal).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)
                assertTrue(markReal.contains("paid"))

                val pendingAfter =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"list_pending_bills","arguments":{"month":"2026-12"}}}""",
                    )!!
                val pendingAfterPayload =
                    json.parseToJsonElement(
                        json.parseToJsonElement(pendingAfter).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                            .jsonObject["text"]!!.jsonPrimitive.content,
                    ).jsonObject
                assertEquals(0L, pendingAfterPayload["count"]!!.jsonPrimitive.long)

                // 5. create_savings_goal
                val goalReply =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"create_savings_goal","arguments":{"name":"Reserva","targetCents":3000000,"category":"EMERGENCY","monthlyAllocationPercentBps":1500,"targetMonth":"2027-12"}}}""",
                    )!!
                assertFalse(json.parseToJsonElement(goalReply).jsonObject["result"]!!.jsonObject["isError"]!!.jsonPrimitive.boolean)
                assertTrue(goalReply.contains("created"))

                // 6. set_variable_budget_cap set + clear
                val capSet =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"set_variable_budget_cap","arguments":{"monthlyCapCents":250000}}}""",
                    )!!
                assertTrue(capSet.contains("updated"))
                val capClear =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"set_variable_budget_cap","arguments":{"monthlyCapCents":0}}}""",
                    )!!
                assertTrue(capClear.contains("cleared"))

                // 7. manage_subscription: create -> update -> deactivate
                val subCreate =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"manage_subscription","arguments":{"action":"create","name":"Spotify","amountCents":2190,"billingDay":5,"categoryName":"Alimentação"}}}""",
                    )!!
                val subCreatePayload =
                    json.parseToJsonElement(
                        json.parseToJsonElement(subCreate).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                            .jsonObject["text"]!!.jsonPrimitive.content,
                    ).jsonObject
                val subId = subCreatePayload["id"]!!.jsonPrimitive.content

                val subUpdate =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"manage_subscription","arguments":{"action":"update","id":"$subId","amountCents":2490}}}""",
                    )!!
                assertTrue(subUpdate.contains("2490"))

                val subDeactivate =
                    server.handleMessage(
                        """{"jsonrpc":"2.0","id":12,"method":"tools/call","params":{"name":"manage_subscription","arguments":{"action":"deactivate","id":"$subId"}}}""",
                    )!!
                assertTrue(subDeactivate.contains("deactivated"))

                val subsAfter =
                    server.handleMessage("""{"jsonrpc":"2.0","id":13,"method":"tools/call","params":{"name":"list_subscriptions"}}""")!!
                val subsAfterPayload =
                    json.parseToJsonElement(
                        json.parseToJsonElement(subsAfter).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0]
                            .jsonObject["text"]!!.jsonPrimitive.content,
                    ).jsonObject
                assertEquals(0L, subsAfterPayload["count"]!!.jsonPrimitive.long)

                // 8. Read-only mode hides new write tools but keeps list_pending_bills
                val roServer = McpStdioServer(GystMcpBackend.openFile(dbPath, readOnly = true))
                val roList = roServer.handleMessage("""{"jsonrpc":"2.0","id":14,"method":"tools/list"}""")!!
                val roToolNames =
                    json.parseToJsonElement(roList).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
                        .map { it.jsonObject["name"]!!.jsonPrimitive.content }
                assertTrue("list_pending_bills" in roToolNames)
                assertFalse("create_savings_goal" in roToolNames)
                assertFalse("set_variable_budget_cap" in roToolNames)
                assertFalse("mark_bill_paid" in roToolNames)
                assertFalse("manage_subscription" in roToolNames)
            } finally {
                Files.deleteIfExists(dbPath)
            }
        }
}
