package com.samluiz.gyst.mcp

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.data.repository.DatabaseHolder
import com.samluiz.gyst.data.repository.SqlBudgetRepository
import com.samluiz.gyst.data.repository.SqlCategoryRepository
import com.samluiz.gyst.data.repository.SqlCreditCardRepository
import com.samluiz.gyst.data.repository.SqlDriverFactory
import com.samluiz.gyst.data.repository.SqlExpenseRepository
import com.samluiz.gyst.data.repository.SqlIncomeRepository
import com.samluiz.gyst.data.repository.SqlRecurringExpenseRepository
import com.samluiz.gyst.data.repository.SqlScheduleRepository
import com.samluiz.gyst.data.repository.SqlSettingsRepository
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.usecase.AddOrUpdateExpenseUseCase
import com.samluiz.gyst.domain.usecase.ComputeCashFlowForecastUseCase
import com.samluiz.gyst.domain.usecase.ComputeMonthlySummaryUseCase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.time.Clock

class GystMcpBackend(
    driverFactory: SqlDriverFactory,
    private val readOnly: Boolean = false,
) {
    private val databaseHolder = DatabaseHolder(driverFactory)
    private val categoryRepository = SqlCategoryRepository(databaseHolder)
    private val budgetRepository = SqlBudgetRepository(databaseHolder)
    private val expenseRepository = SqlExpenseRepository(databaseHolder)
    private val incomeRepository = SqlIncomeRepository(databaseHolder)
    private val creditCardRepository = SqlCreditCardRepository(databaseHolder)
    private val recurringExpenseRepository = SqlRecurringExpenseRepository(databaseHolder)
    private val scheduleRepository = SqlScheduleRepository(databaseHolder)
    private val settingsRepository = SqlSettingsRepository(databaseHolder)

    private val computeMonthlySummary =
        ComputeMonthlySummaryUseCase(
            budgetRepository = budgetRepository,
            expenseRepository = expenseRepository,
            scheduleRepository = scheduleRepository,
            incomeRepository = incomeRepository,
        )
    private val computeCashFlowForecast =
        ComputeCashFlowForecastUseCase(
            budgetRepository = budgetRepository,
            scheduleRepository = scheduleRepository,
            recurringExpenseRepository = recurringExpenseRepository,
            expenseRepository = expenseRepository,
            incomeRepository = incomeRepository,
        )
    private val addOrUpdateExpense = AddOrUpdateExpenseUseCase(expenseRepository)

    fun toolDefinitions(): JsonArray =
        buildJsonArray {
            add(
                toolDef(
                    name = "get_monthly_summary",
                    description =
                        "Get the Gyst monthly financial summary (income, spent, commitments, remaining, and per-category totals). " +
                            "All monetary values are in integer cents (e.g. 15000 = R$ 150.00).",
                    properties =
                        buildJsonObject {
                            put("month", stringProp("Optional cycle month in YYYY-MM format (defaults to current cycle month)."))
                        },
                ),
            )
            add(
                toolDef(
                    name = "list_expenses",
                    description = "List expenses for a given cycle month (or current month), optionally filtered by category name.",
                    properties =
                        buildJsonObject {
                            put("month", stringProp("Optional cycle month in YYYY-MM format."))
                            put("category", stringProp("Optional case-insensitive category name filter."))
                            put("limit", intProp("Optional max number of expenses to return (default 50, max 200)."))
                        },
                ),
            )
            add(
                toolDef(
                    name = "list_credit_cards",
                    description = "List all configured credit cards with closing day, due day, and credit limit in cents.",
                    properties = buildJsonObject {},
                ),
            )
            add(
                toolDef(
                    name = "get_forecast_12m",
                    description = "Compute the 12-month cash flow forecast starting from the given (or current) cycle month.",
                    properties =
                        buildJsonObject {
                            put("startMonth", stringProp("Optional start month in YYYY-MM format."))
                        },
                ),
            )
            if (!readOnly) {
                add(
                    toolDef(
                        name = "add_expense",
                        description = "Add a new expense to Gyst. Monetary amount must be integer cents (e.g. 4590 for R$ 45.90).",
                        properties =
                            buildJsonObject {
                                put("title", stringProp("Short description of the expense (e.g. 'Padaria Central')."))
                                put("amountCents", intProp("Positive integer amount in cents (e.g. 4590 = R$ 45.90)."))
                                put("date", stringProp("Date of the expense in YYYY-MM-DD format."))
                                put("categoryName", stringProp("Optional category name (matched case-insensitively; defaults to first category)."))
                                put("paymentMethod", stringProp("Optional payment method: DEBIT, CREDIT, PIX, or CASH (default DEBIT)."))
                                put("creditCardId", stringProp("Optional credit card ID when paymentMethod is CREDIT."))
                                put("notes", stringProp("Optional notes."))
                            },
                        required = listOf("title", "amountCents", "date"),
                    ),
                )
                add(
                    toolDef(
                        name = "add_income",
                        description = "Add a new income entry to Gyst. Monetary amount must be integer cents.",
                        properties =
                            buildJsonObject {
                                put("title", stringProp("Description of the income (e.g. 'Salário', 'Freelance')."))
                                put("amountCents", intProp("Positive integer amount in cents."))
                                put("date", stringProp("Date received in YYYY-MM-DD format."))
                                put("notes", stringProp("Optional notes."))
                            },
                        required = listOf("title", "amountCents", "date"),
                    ),
                )
            }
        }

    suspend fun callTool(
        name: String,
        arguments: JsonObject,
    ): JsonObject =
        when (name) {
            "get_monthly_summary" -> handleGetMonthlySummary(arguments)
            "list_expenses" -> handleListExpenses(arguments)
            "list_credit_cards" -> handleListCreditCards()
            "get_forecast_12m" -> handleGetForecast12m(arguments)
            "add_expense" -> {
                require(!readOnly) { "Server is running in --read-only mode." }
                handleAddExpense(arguments)
            }
            "add_income" -> {
                require(!readOnly) { "Server is running in --read-only mode." }
                handleAddIncome(arguments)
            }
            else -> error("Unknown tool: $name")
        }

    private suspend fun loadCycleConfig(): FinancialCycleConfig {
        val mode =
            settingsRepository.getString("budget_cycle_mode")
                ?.let { raw -> BudgetCycleMode.entries.firstOrNull { it.name == raw } }
                ?: BudgetCycleMode.CALENDAR_MONTH
        val customDay = settingsRepository.getString("budget_cycle_custom_day")?.toIntOrNull() ?: 1
        return FinancialCycleConfig(mode = mode, customDay = customDay)
    }

    private suspend fun resolveMonth(raw: String?): YearMonth {
        if (!raw.isNullOrBlank()) {
            val parts = raw.trim().split("-")
            require(parts.size == 2) { "Invalid month format '$raw'. Expected YYYY-MM." }
            return YearMonth(parts[0].toInt(), parts[1].toInt())
        }
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        return FinancialCycle.cycleMonthForDate(today, loadCycleConfig())
    }

    private suspend fun handleGetMonthlySummary(arguments: JsonObject): JsonObject {
        val month = resolveMonth(arguments.stringArg("month"))
        val cycleConfig = loadCycleConfig()
        val categoriesById = categoryRepository.list().associateBy { it.id }
        val summary = computeMonthlySummary(yearMonth = month, cycleConfig = cycleConfig)
        return buildJsonObject {
            put("month", month.toString())
            put("cycleStartDate", summary.cycleStartDate?.toString() ?: "")
            put("cycleEndDate", summary.cycleEndDate?.toString() ?: "")
            put("cycleLifecycle", summary.cycleLifecycle.name)
            put("totalIncomeCents", summary.totalIncomeCents)
            put("loggedIncomeCents", summary.loggedIncomeCents)
            put("plannedIncomeCents", summary.plannedIncomeCents)
            put("spentTotalCents", summary.spentTotalCents)
            put("commitmentsCents", summary.commitmentsCents)
            put("goalAllocationCents", summary.goalAllocationCents)
            put("remainingTotalCents", summary.remainingTotalCents)
            put(
                "categories",
                buildJsonArray {
                    summary.perCategory
                        .sortedByDescending { it.spentCents }
                        .forEach { cat ->
                            add(
                                buildJsonObject {
                                    put("categoryId", cat.categoryId)
                                    put("categoryName", categoriesById[cat.categoryId]?.name ?: cat.categoryId)
                                    put("plannedCents", cat.plannedCents)
                                    put("spentCents", cat.spentCents)
                                    put("remainingCents", cat.remainingCents)
                                },
                            )
                        }
                },
            )
        }
    }

    private suspend fun handleListExpenses(arguments: JsonObject): JsonObject {
        val month = resolveMonth(arguments.stringArg("month"))
        val cycleConfig = loadCycleConfig()
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(month, cycleConfig)
        val limit = (arguments.intArg("limit") ?: 50).coerceIn(1, 200)
        val categoryFilter = arguments.stringArg("category")?.trim()?.lowercase()
        val categoriesById = categoryRepository.list().associateBy { it.id }
        val cardsById = creditCardRepository.list().associateBy { it.id }

        val all =
            if (cycleConfig.isCustomCycle) {
                expenseRepository.byDateRange(cycleStart, cycleEnd)
            } else {
                expenseRepository.byMonth(month)
            }
        val filtered =
            all
                .filter { expense ->
                    if (categoryFilter.isNullOrBlank()) {
                        true
                    } else {
                        val catName = categoriesById[expense.categoryId]?.name?.lowercase().orEmpty()
                        catName.contains(categoryFilter)
                    }
                }
                .take(limit)

        return buildJsonObject {
            put("month", month.toString())
            put("count", filtered.size)
            put("totalCents", filtered.sumOf { it.amountCents })
            put(
                "expenses",
                buildJsonArray {
                    filtered.forEach { e ->
                        add(
                            buildJsonObject {
                                put("id", e.id)
                                put("title", e.displayDescription() ?: "")
                                put("amountCents", e.amountCents)
                                put("date", e.occurredAt.toString())
                                put("categoryId", e.categoryId)
                                put("categoryName", categoriesById[e.categoryId]?.name ?: e.categoryId)
                                put("paymentMethod", e.paymentMethod.name)
                                e.creditCardId?.let { cardId ->
                                    put("creditCardId", cardId)
                                    put("creditCardName", cardsById[cardId]?.name ?: cardId)
                                }
                                e.note?.takeIf { it.isNotBlank() }?.let { put("notes", it) }
                            },
                        )
                    }
                },
            )
        }
    }

    private suspend fun handleListCreditCards(): JsonObject {
        val cards = creditCardRepository.list()
        return buildJsonObject {
            put("count", cards.size)
            put(
                "creditCards",
                buildJsonArray {
                    cards.forEach { card ->
                        add(
                            buildJsonObject {
                                put("id", card.id)
                                put("name", card.name)
                                put("closingDay", card.closingDay)
                                put("dueDay", card.dueDay)
                                put("active", card.active)
                            },
                        )
                    }
                },
            )
        }
    }

    private suspend fun handleGetForecast12m(arguments: JsonObject): JsonObject {
        val startMonth = resolveMonth(arguments.stringArg("startMonth"))
        val cycleConfig = loadCycleConfig()
        val forecast =
            computeCashFlowForecast(
                fromDate = LocalDate(startMonth.year, startMonth.month, 1),
                monthsAhead = 12,
                cycleConfig = cycleConfig,
            )
        return buildJsonObject {
            put("startMonth", startMonth.toString())
            put(
                "months",
                buildJsonArray {
                    forecast.forEach { point ->
                        add(
                            buildJsonObject {
                                put("month", point.yearMonth.toString())
                                put("incomeCents", point.incomeCents)
                                put("commitmentsCents", point.commitmentsCents)
                                put("expectedSpendCents", point.expectedSpendCents)
                                put("expectedFreeBalanceCents", point.expectedFreeBalanceCents)
                            },
                        )
                    }
                },
            )
        }
    }

    private suspend fun handleAddExpense(arguments: JsonObject): JsonObject {
        val title = arguments.stringArg("title")?.trim().orEmpty()
        require(title.isNotEmpty()) { "title is required." }
        val amountCents = arguments.longArg("amountCents") ?: error("amountCents is required.")
        require(amountCents > 0L) { "amountCents must be positive." }
        val dateStr = arguments.stringArg("date")?.trim().orEmpty()
        val date = LocalDate.parse(dateStr)

        val categories = categoryRepository.list()
        require(categories.isNotEmpty()) { "No categories exist in Gyst database." }
        val requestedCategory = arguments.stringArg("categoryName")?.trim()
        val category =
            if (!requestedCategory.isNullOrBlank()) {
                categories.firstOrNull { it.name.equals(requestedCategory, ignoreCase = true) }
                    ?: categories.firstOrNull { it.name.contains(requestedCategory, ignoreCase = true) }
                    ?: categories.first()
            } else {
                categories.first()
            }

        val paymentMethod =
            arguments.stringArg("paymentMethod")
                ?.trim()
                ?.uppercase()
                ?.let { raw -> PaymentMethod.entries.firstOrNull { it.name == raw } }
                ?: PaymentMethod.DEBIT
        val creditCardId = arguments.stringArg("creditCardId")?.trim()?.takeIf { it.isNotEmpty() }
        val notes = arguments.stringArg("notes")?.trim()?.takeIf { it.isNotEmpty() }
        val id = "mcp-exp-${UUID.randomUUID()}"

        val expense =
            Expense(
                id = id,
                occurredAt = date,
                amountCents = amountCents,
                categoryId = category.id,
                note = notes ?: title,
                merchant = title,
                paymentMethod = paymentMethod,
                creditCardId = creditCardId,
                createdAt = Clock.System.now(),
            )
        addOrUpdateExpense(expense)

        return buildJsonObject {
            put("status", "created")
            put("id", id)
            put("title", title)
            put("amountCents", amountCents)
            put("date", date.toString())
            put("categoryName", category.name)
            put("paymentMethod", paymentMethod.name)
        }
    }

    private suspend fun handleAddIncome(arguments: JsonObject): JsonObject {
        val title = arguments.stringArg("title")?.trim().orEmpty()
        require(title.isNotEmpty()) { "title is required." }
        val amountCents = arguments.longArg("amountCents") ?: error("amountCents is required.")
        require(amountCents > 0L) { "amountCents must be positive." }
        val dateStr = arguments.stringArg("date")?.trim().orEmpty()
        val date = LocalDate.parse(dateStr)
        val notes = arguments.stringArg("notes")?.trim()?.takeIf { it.isNotEmpty() }
        val description = if (notes != null) "$title — $notes" else title
        val id = "mcp-inc-${UUID.randomUUID()}"

        incomeRepository.upsert(
            IncomeEntry(
                id = id,
                receivedAt = date,
                amountCents = amountCents,
                description = description,
                createdAt = Clock.System.now(),
            ),
        )

        return buildJsonObject {
            put("status", "created")
            put("id", id)
            put("title", title)
            put("amountCents", amountCents)
            put("date", date.toString())
        }
    }

    companion object {
        fun openFile(
            dbPath: Path,
            readOnly: Boolean = false,
        ): GystMcpBackend {
            Files.createDirectories(dbPath.parent)
            val factory =
                object : SqlDriverFactory {
                    override fun createDriver(): SqlDriver {
                        val driver = JdbcSqliteDriver("jdbc:sqlite:${dbPath.toAbsolutePath()}?foreign_keys=on")
                        if (!Files.exists(dbPath) || Files.size(dbPath) == 0L) {
                            GystDatabase.Schema.create(driver)
                            driver.execute(null, "PRAGMA user_version = ${GystDatabase.Schema.version}", 0)
                        }
                        return driver
                    }
                }
            return GystMcpBackend(driverFactory = factory, readOnly = readOnly)
        }
    }
}

private fun JsonObject.stringArg(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.intArg(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

private fun JsonObject.longArg(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull

private fun stringProp(description: String): JsonObject =
    buildJsonObject {
        put("type", "string")
        put("description", description)
    }

private fun intProp(description: String): JsonObject =
    buildJsonObject {
        put("type", "integer")
        put("description", description)
    }

private fun toolDef(
    name: String,
    description: String,
    properties: JsonObject,
    required: List<String> = emptyList(),
): JsonObject =
    buildJsonObject {
        put("name", name)
        put("description", description)
        put(
            "inputSchema",
            buildJsonObject {
                put("type", "object")
                put("properties", properties)
                if (required.isNotEmpty()) {
                    put(
                        "required",
                        buildJsonArray {
                            required.forEach { add(JsonPrimitive(it)) }
                        },
                    )
                }
            },
        )
    }
