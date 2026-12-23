package com.samluiz.gyst.mcp

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.data.repository.DatabaseHolder
import com.samluiz.gyst.data.repository.SqlBudgetRepository
import com.samluiz.gyst.data.repository.SqlCategoryRepository
import com.samluiz.gyst.data.repository.SqlCommitmentPaymentRepository
import com.samluiz.gyst.data.repository.SqlCreditCardRepository
import com.samluiz.gyst.data.repository.SqlDriverFactory
import com.samluiz.gyst.data.repository.SqlExpenseRepository
import com.samluiz.gyst.data.repository.SqlIncomeRepository
import com.samluiz.gyst.data.repository.SqlInstallmentRepository
import com.samluiz.gyst.data.repository.SqlPlannedExpenseRepository
import com.samluiz.gyst.data.repository.SqlPlannedIncomeRepository
import com.samluiz.gyst.data.repository.SqlRecurringExpenseRepository
import com.samluiz.gyst.data.repository.SqlSavingsRepository
import com.samluiz.gyst.data.repository.SqlScheduleRepository
import com.samluiz.gyst.data.repository.SqlSettingsRepository
import com.samluiz.gyst.data.repository.SqlSubscriptionRepository
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinanceSettingKeys
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.GoalCategory
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.SubscriptionBillingMode
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceSettingKeys
import com.samluiz.gyst.domain.repository.dueItemsForCycle
import com.samluiz.gyst.domain.usecase.AddOrUpdateExpenseUseCase
import com.samluiz.gyst.domain.usecase.ComputeCashFlowForecastUseCase
import com.samluiz.gyst.domain.usecase.ComputeMonthlySummaryUseCase
import com.samluiz.gyst.domain.usecase.DeleteExpenseUseCase
import com.samluiz.gyst.domain.usecase.MarkSchedulePaidUseCase
import com.samluiz.gyst.domain.usecase.ReplanScenario
import com.samluiz.gyst.domain.usecase.simulateReplan
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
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
    private val subscriptionRepository = SqlSubscriptionRepository(databaseHolder)
    private val installmentRepository = SqlInstallmentRepository(databaseHolder)
    private val plannedExpenseRepository = SqlPlannedExpenseRepository(databaseHolder)
    private val plannedIncomeRepository = SqlPlannedIncomeRepository(databaseHolder)
    private val scheduleRepository = SqlScheduleRepository(databaseHolder)
    private val settingsRepository = SqlSettingsRepository(databaseHolder)
    private val savingsRepository = SqlSavingsRepository(databaseHolder)
    private val commitmentPaymentRepository = SqlCommitmentPaymentRepository(databaseHolder)
    private val markSchedulePaidUseCase = MarkSchedulePaidUseCase(commitmentPaymentRepository)

    private val computeMonthlySummary =
        ComputeMonthlySummaryUseCase(
            budgetRepository = budgetRepository,
            expenseRepository = expenseRepository,
            scheduleRepository = scheduleRepository,
            incomeRepository = incomeRepository,
            plannedIncomeRepository = plannedIncomeRepository,
        )
    private val computeCashFlowForecast =
        ComputeCashFlowForecastUseCase(
            budgetRepository = budgetRepository,
            scheduleRepository = scheduleRepository,
            recurringExpenseRepository = recurringExpenseRepository,
            expenseRepository = expenseRepository,
            incomeRepository = incomeRepository,
            plannedIncomeRepository = plannedIncomeRepository,
        )
    private val addOrUpdateExpense = AddOrUpdateExpenseUseCase(expenseRepository)
    private val deleteExpense = DeleteExpenseUseCase(expenseRepository)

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
                    description = "List expenses for a given cycle month (or current month), optionally filtered by category name or text query.",
                    properties =
                        buildJsonObject {
                            put("month", stringProp("Optional cycle month in YYYY-MM format."))
                            put("category", stringProp("Optional case-insensitive category name filter."))
                            put("query", stringProp("Optional case-insensitive substring filter matching title, merchant, or notes."))
                            put("limit", intProp("Optional max number of expenses to return (default 50, max 200)."))
                        },
                ),
            )
            add(
                toolDef(
                    name = "list_categories",
                    description = "List all expense categories configured in Gyst.",
                    properties = buildJsonObject {},
                ),
            )
            add(
                toolDef(
                    name = "list_credit_cards",
                    description = "List all configured credit cards with closing day and due day.",
                    properties = buildJsonObject {},
                ),
            )
            add(
                toolDef(
                    name = "list_planned_expenses",
                    description = "List active planned expenses and open-bill card partials.",
                    properties = buildJsonObject {},
                ),
            )
            add(
                toolDef(
                    name = "list_subscriptions",
                    description = "List active recurring subscriptions.",
                    properties = buildJsonObject {},
                ),
            )
            add(
                toolDef(
                    name = "list_installments",
                    description = "List active installment plans.",
                    properties = buildJsonObject {},
                ),
            )
            add(
                toolDef(
                    name = "list_pending_bills",
                    description = "List unpaid (DUE) scheduled bills, subscriptions, installments, and planned expenses for a cycle month.",
                    properties =
                        buildJsonObject {
                            put("month", stringProp("Optional cycle month in YYYY-MM format (defaults to current cycle month)."))
                        },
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
            add(
                toolDef(
                    name = "simulate_replan",
                    description =
                        "Simulate how an extra expense (optionally split in installments), monthly spending cut, or extra income " +
                            "impacts this month's free cash, daily safe-to-spend, and the next 6-12 months.",
                    properties =
                        buildJsonObject {
                            put("month", stringProp("Optional cycle month in YYYY-MM format."))
                            put("extraExpenseCents", intProp("Optional extra purchase amount in cents."))
                            put("installments", intProp("Optional number of installments (1-12, default 1)."))
                            put("monthlyReductionCents", intProp("Optional monthly spending reduction in cents."))
                            put("extraIncomeCents", intProp("Optional one-time extra income in cents."))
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
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("title", "amountCents", "date"),
                    ),
                )
                add(
                    toolDef(
                        name = "update_expense",
                        description = "Update an existing expense by ID (amount, title, category, date, or payment method).",
                        properties =
                            buildJsonObject {
                                put("id", stringProp("ID of the expense to update."))
                                put("title", stringProp("Optional new title/merchant."))
                                put("amountCents", intProp("Optional new positive amount in cents."))
                                put("date", stringProp("Optional new date in YYYY-MM-DD format."))
                                put("categoryName", stringProp("Optional new category name."))
                                put("paymentMethod", stringProp("Optional new payment method: DEBIT, CREDIT, PIX, or CASH."))
                                put("notes", stringProp("Optional new notes."))
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("id"),
                    ),
                )
                add(
                    toolDef(
                        name = "delete_expense",
                        description = "Delete an expense by ID.",
                        properties =
                            buildJsonObject {
                                put("id", stringProp("ID of the expense to delete."))
                                put("dryRun", boolProp("If true, preview the deletion without writing to the database."))
                            },
                        required = listOf("id"),
                    ),
                )
                add(
                    toolDef(
                        name = "recategorize_merchant",
                        description = "Bulk-recategorize all expenses matching a merchant name to a target category.",
                        properties =
                            buildJsonObject {
                                put("merchant", stringProp("Merchant name (normalized case-insensitively)."))
                                put("categoryName", stringProp("Target category name."))
                                put("dryRun", boolProp("If true, report how many expenses would be updated without writing."))
                            },
                        required = listOf("merchant", "categoryName"),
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
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("title", "amountCents", "date"),
                    ),
                )
                add(
                    toolDef(
                        name = "add_planned_expense",
                        description = "Add a planned future expense (and its DUE schedule entry) so it appears in cash flow forecast.",
                        properties =
                            buildJsonObject {
                                put("name", stringProp("Name of the planned expense (e.g. 'IPVA 2027')."))
                                put("amountCents", intProp("Positive integer amount in cents."))
                                put("dueDate", stringProp("Due date in YYYY-MM-DD format."))
                                put("categoryName", stringProp("Optional category name."))
                                put("creditCardId", stringProp("Optional credit card ID."))
                                put("notes", stringProp("Optional notes."))
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("name", "amountCents", "dueDate"),
                    ),
                )
                add(
                    toolDef(
                        name = "set_card_bill_partial",
                        description =
                            "Record an open-bill partial estimate for a credit card (auto-reconciled when Open Finance emits the closed bill).",
                        properties =
                            buildJsonObject {
                                put("creditCardId", stringProp("Credit card ID (from list_credit_cards)."))
                                put("amountCents", intProp("Positive integer partial bill amount in cents."))
                                put("dueDate", stringProp("Bill due date in YYYY-MM-DD format."))
                                put("categoryName", stringProp("Optional category name."))
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("creditCardId", "amountCents", "dueDate"),
                    ),
                )
                add(
                    toolDef(
                        name = "create_savings_goal",
                        description = "Create a new savings goal in Gyst. Monetary amounts must be integer cents.",
                        properties =
                            buildJsonObject {
                                put("name", stringProp("Name of the savings goal (e.g. 'Reserva de emergência')."))
                                put("targetCents", intProp("Positive target amount in cents."))
                                put("category", stringProp("Optional goal category: EMERGENCY, TRAVEL, HOME, EDUCATION, RETIREMENT, or CUSTOM (default CUSTOM)."))
                                put("allocatedCents", intProp("Optional already-saved amount in cents (default 0)."))
                                put("monthlyAllocationPercentBps", intProp("Optional monthly allocation in basis points (0-10000; e.g. 1000 = 10%)."))
                                put("targetMonth", stringProp("Optional target month in YYYY-MM format."))
                                put("priority", intProp("Optional priority integer (default 0)."))
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("name", "targetCents"),
                    ),
                )
                add(
                    toolDef(
                        name = "set_variable_budget_cap",
                        description = "Set or clear the monthly variable spending budget cap used by forecasts and alerts.",
                        properties =
                            buildJsonObject {
                                put("monthlyCapCents", intProp("Monthly variable cap in cents. Pass 0 to clear the cap."))
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("monthlyCapCents"),
                    ),
                )
                add(
                    toolDef(
                        name = "mark_bill_paid",
                        description = "Mark a pending (DUE) scheduled bill/commitment as PAID (and log expense in MANUAL ledger mode).",
                        properties =
                            buildJsonObject {
                                put("scheduleItemId", stringProp("ID of the DUE schedule item (from list_pending_bills)."))
                                put("categoryName", stringProp("Optional category name override when recording the expense."))
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("scheduleItemId"),
                    ),
                )
                add(
                    toolDef(
                        name = "manage_subscription",
                        description = "Create, update amount/details, or deactivate a recurring subscription.",
                        properties =
                            buildJsonObject {
                                put("action", stringProp("Operation to perform: 'create', 'update', or 'deactivate'."))
                                put("id", stringProp("Subscription ID (for 'update' or 'deactivate')."))
                                put("name", stringProp("Subscription name (required for 'create'; can also match for 'update'/'deactivate')."))
                                put("amountCents", intProp("Monthly amount in cents (required for 'create'; optional new amount for 'update')."))
                                put("billingDay", intProp("Billing day of month (1-31, default 10)."))
                                put("categoryName", stringProp("Optional category name."))
                                put("creditCardId", stringProp("Optional credit card ID."))
                                put("startMonth", stringProp("Optional start month in YYYY-MM format (defaults to current cycle month)."))
                                put("endMonth", stringProp("Optional end month in YYYY-MM format."))
                                put("matchKeyword", stringProp("Optional merchant matching keyword."))
                                put("dryRun", boolProp("If true, preview the change without writing to the database."))
                            },
                        required = listOf("action"),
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
            "list_categories" -> handleListCategories()
            "list_credit_cards" -> handleListCreditCards()
            "list_planned_expenses" -> handleListPlannedExpenses()
            "list_subscriptions" -> handleListSubscriptions()
            "list_installments" -> handleListInstallments()
            "list_pending_bills" -> handleListPendingBills(arguments)
            "get_forecast_12m" -> handleGetForecast12m(arguments)
            "simulate_replan" -> handleSimulateReplan(arguments)
            "add_expense" -> requireWritable { handleAddExpense(arguments) }
            "update_expense" -> requireWritable { handleUpdateExpense(arguments) }
            "delete_expense" -> requireWritable { handleDeleteExpense(arguments) }
            "recategorize_merchant" -> requireWritable { handleRecategorizeMerchant(arguments) }
            "add_income" -> requireWritable { handleAddIncome(arguments) }
            "add_planned_expense" -> requireWritable { handleAddPlannedExpense(arguments) }
            "set_card_bill_partial" -> requireWritable { handleSetCardBillPartial(arguments) }
            "create_savings_goal" -> requireWritable { handleCreateSavingsGoal(arguments) }
            "set_variable_budget_cap" -> requireWritable { handleSetVariableBudgetCap(arguments) }
            "mark_bill_paid" -> requireWritable { handleMarkBillPaid(arguments) }
            "manage_subscription" -> requireWritable { handleManageSubscription(arguments) }
            else -> error("Unknown tool: $name")
        }

    private inline fun requireWritable(block: () -> JsonObject): JsonObject {
        require(!readOnly) { "Server is running in --read-only mode." }
        return block()
    }

    private suspend fun loadCycleConfig(): FinancialCycleConfig {
        val mode = BudgetCycleMode.fromId(settingsRepository.getString(FinanceSettingKeys.CYCLE_MODE))
        val customDay = settingsRepository.getString(FinanceSettingKeys.CYCLE_CUSTOM_DAY)?.toIntOrNull()?.coerceIn(1, 31) ?: 1
        return FinancialCycleConfig(mode = mode, customDay = customDay)
    }

    private suspend fun loadIncludeRefundsAsIncome(): Boolean =
        settingsRepository.getString(FinanceSettingKeys.INCLUDE_REFUNDS_AS_INCOME)?.let { it != "false" } ?: true

    private suspend fun loadLedgerMode(): LedgerMode =
        when (settingsRepository.getString(OpenFinanceSettingKeys.LEDGER_MODE)) {
            LedgerMode.OPEN_FINANCE.name -> LedgerMode.OPEN_FINANCE
            else -> LedgerMode.MANUAL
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

    private suspend fun resolveCategory(requestedName: String?): com.samluiz.gyst.domain.model.Category {
        val categories = categoryRepository.list()
        require(categories.isNotEmpty()) { "No categories exist in Gyst database." }
        val trimmed = requestedName?.trim()
        return if (!trimmed.isNullOrBlank()) {
            categories.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
                ?: categories.firstOrNull { it.name.contains(trimmed, ignoreCase = true) }
                ?: categories.first()
        } else {
            categories.first()
        }
    }

    private suspend fun handleGetMonthlySummary(arguments: JsonObject): JsonObject {
        val month = resolveMonth(arguments.stringArg("month"))
        val cycleConfig = loadCycleConfig()
        val categoriesById = categoryRepository.list().associateBy { it.id }
        val summary =
            computeMonthlySummary(
                yearMonth = month,
                cycleConfig = cycleConfig,
                includeRefundsAsIncome = loadIncludeRefundsAsIncome(),
            )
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
        val queryFilter = arguments.stringArg("query")?.trim()?.lowercase()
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
                    val matchesCategory =
                        if (categoryFilter.isNullOrBlank()) {
                            true
                        } else {
                            val catName = categoriesById[expense.categoryId]?.name?.lowercase().orEmpty()
                            catName.contains(categoryFilter)
                        }
                    val matchesQuery =
                        if (queryFilter.isNullOrBlank()) {
                            true
                        } else {
                            val title = expense.displayDescription()?.lowercase().orEmpty()
                            val note = expense.note?.lowercase().orEmpty()
                            title.contains(queryFilter) || note.contains(queryFilter)
                        }
                    matchesCategory && matchesQuery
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

    private suspend fun handleListCategories(): JsonObject {
        val categories = categoryRepository.list()
        return buildJsonObject {
            put("count", categories.size)
            put(
                "categories",
                buildJsonArray {
                    categories.forEach { cat ->
                        add(
                            buildJsonObject {
                                put("id", cat.id)
                                put("name", cat.name)
                                put("type", cat.type.name)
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

    private suspend fun handleListPlannedExpenses(): JsonObject {
        val items = plannedExpenseRepository.listActive()
        val categoriesById = categoryRepository.list().associateBy { it.id }
        val cardsById = creditCardRepository.list().associateBy { it.id }
        return buildJsonObject {
            put("count", items.size)
            put("totalCents", items.sumOf { it.amountCents })
            put(
                "plannedExpenses",
                buildJsonArray {
                    items.forEach { item ->
                        add(
                            buildJsonObject {
                                put("id", item.id)
                                put("name", item.name)
                                put("amountCents", item.amountCents)
                                put("dueDate", item.dueDate.toString())
                                put("categoryName", categoriesById[item.categoryId]?.name ?: item.categoryId)
                                put("isCardBillPartial", item.isCardBillPartial)
                                item.creditCardId?.let { cardId ->
                                    put("creditCardId", cardId)
                                    put("creditCardName", cardsById[cardId]?.name ?: cardId)
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    private suspend fun handleListSubscriptions(): JsonObject {
        val subs = subscriptionRepository.listActive()
        val categoriesById = categoryRepository.list().associateBy { it.id }
        return buildJsonObject {
            put("count", subs.size)
            put("totalMonthlyCents", subs.sumOf { it.amountCents })
            put(
                "subscriptions",
                buildJsonArray {
                    subs.forEach { sub ->
                        add(
                            buildJsonObject {
                                put("id", sub.id)
                                put("name", sub.name)
                                put("amountCents", sub.amountCents)
                                put("billingDay", sub.billingDay)
                                put("categoryName", categoriesById[sub.categoryId]?.name ?: sub.categoryId)
                            },
                        )
                    }
                },
            )
        }
    }

    private suspend fun handleListInstallments(): JsonObject {
        val plans = installmentRepository.listActive()
        val categoriesById = categoryRepository.list().associateBy { it.id }
        return buildJsonObject {
            put("count", plans.size)
            put(
                "installments",
                buildJsonArray {
                    plans.forEach { plan ->
                        add(
                            buildJsonObject {
                                put("id", plan.id)
                                put("name", plan.name)
                                put("totalAmountCents", plan.totalAmountCents)
                                put("monthlyAmountCents", plan.monthlyAmountCents)
                                put("totalInstallments", plan.totalInstallments)
                                put("startYearMonth", plan.startYearMonth.toString())
                                put("endYearMonth", plan.endYearMonth.toString())
                                put("categoryName", categoriesById[plan.categoryId]?.name ?: plan.categoryId)
                            },
                        )
                    }
                },
            )
        }
    }

    private suspend fun handleListPendingBills(arguments: JsonObject): JsonObject {
        val month = resolveMonth(arguments.stringArg("month"))
        val cycleConfig = loadCycleConfig()
        val dueItems = scheduleRepository.dueItemsForCycle(month, cycleConfig)
        val subsById = subscriptionRepository.list().associateBy { it.id }
        val instById = installmentRepository.list().associateBy { it.id }
        val plannedById = plannedExpenseRepository.listActive().associateBy { it.id }
        val categoriesById = categoryRepository.list().associateBy { it.id }
        val cardsById = creditCardRepository.list().associateBy { it.id }
        return buildJsonObject {
            put("month", month.toString())
            put("count", dueItems.size)
            put("totalCents", dueItems.sumOf { it.amountCents })
            put(
                "pendingBills",
                buildJsonArray {
                    dueItems.forEach { item ->
                        val name =
                            when (item.kind) {
                                ScheduleKind.SUBSCRIPTION -> subsById[item.refId]?.name ?: "Assinatura"
                                ScheduleKind.INSTALLMENT -> instById[item.refId]?.name ?: "Parcela"
                                ScheduleKind.PLANNED -> plannedById[item.refId]?.name ?: "Despesa prevista"
                            }
                        val cardId =
                            when (item.kind) {
                                ScheduleKind.SUBSCRIPTION -> subsById[item.refId]?.creditCardId
                                ScheduleKind.INSTALLMENT -> instById[item.refId]?.creditCardId
                                ScheduleKind.PLANNED -> plannedById[item.refId]?.creditCardId
                            }
                        add(
                            buildJsonObject {
                                put("scheduleItemId", item.id)
                                put("kind", item.kind.name)
                                put("refId", item.refId)
                                put("name", name)
                                put("amountCents", item.amountCents)
                                put("dueDate", item.dueDate.toString())
                                put("categoryName", categoriesById[item.categoryId]?.name ?: item.categoryId)
                                cardId?.let { id ->
                                    put("creditCardId", id)
                                    put("creditCardName", cardsById[id]?.name ?: id)
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    private suspend fun handleCreateSavingsGoal(arguments: JsonObject): JsonObject {
        val name = arguments.stringArg("name")?.trim().orEmpty()
        require(name.isNotEmpty()) { "name is required." }
        val targetCents = arguments.longArg("targetCents") ?: error("targetCents is required.")
        require(targetCents > 0L) { "targetCents must be positive." }
        val allocatedCents = (arguments.longArg("allocatedCents") ?: 0L).coerceAtLeast(0L)
        val pctBps = (arguments.intArg("monthlyAllocationPercentBps") ?: 0).coerceIn(0, 10_000)
        val category =
            arguments.stringArg("category")
                ?.trim()
                ?.uppercase()
                ?.let { raw -> GoalCategory.entries.firstOrNull { it.name == raw } }
                ?: GoalCategory.CUSTOM
        val targetMonth = arguments.stringArg("targetMonth")?.trim()?.takeIf { it.isNotEmpty() }?.let { resolveMonth(it) }
        val priority = arguments.intArg("priority") ?: 0
        val dryRun = arguments.boolArg("dryRun") == true
        val id = "mcp-goal-${UUID.randomUUID()}"

        if (!dryRun) {
            savingsRepository.upsertGoal(
                SavingsGoal(
                    id = id,
                    name = name,
                    category = category,
                    targetAmountCents = targetCents,
                    allocatedCents = allocatedCents,
                    monthlyAllocationPercentBps = pctBps,
                    targetMonth = targetMonth,
                    priority = priority,
                    active = true,
                    createdAt = Clock.System.now(),
                ),
            )
        }

        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "created")
            put("id", id)
            put("name", name)
            put("category", category.name)
            put("targetCents", targetCents)
            put("allocatedCents", allocatedCents)
            put("monthlyAllocationPercentBps", pctBps)
            targetMonth?.let { put("targetMonth", it.toString()) }
        }
    }

    private suspend fun handleSetVariableBudgetCap(arguments: JsonObject): JsonObject {
        val rawCap = arguments.longArg("monthlyCapCents") ?: error("monthlyCapCents is required.")
        require(rawCap >= 0L) { "monthlyCapCents must be non-negative (0 clears the cap)." }
        val dryRun = arguments.boolArg("dryRun") == true
        val normalized = rawCap.takeIf { it > 0L }
        if (!dryRun) {
            settingsRepository.setString(
                "planning.variable_budget_target_cents",
                normalized?.toString().orEmpty(),
            )
        }
        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else if (normalized == null) "cleared" else "updated")
            put("monthlyCapCents", normalized ?: 0L)
        }
    }

    private suspend fun handleMarkBillPaid(arguments: JsonObject): JsonObject {
        val scheduleItemId = arguments.stringArg("scheduleItemId")?.trim().orEmpty()
        require(scheduleItemId.isNotEmpty()) { "scheduleItemId is required." }
        val item = scheduleRepository.findById(scheduleItemId)
            ?: error("Schedule item not found: $scheduleItemId")
        val dryRun = arguments.boolArg("dryRun") == true
        if (item.status != ScheduleStatus.DUE) {
            return buildJsonObject {
                put("status", "already_settled")
                put("scheduleItemId", item.id)
                put("currentStatus", item.status.name)
            }
        }
        val categoryId =
            arguments.stringArg("categoryName")?.let { resolveCategory(it).id } ?: item.categoryId
        val ledgerMode = loadLedgerMode()
        if (!dryRun) {
            if (ledgerMode == LedgerMode.OPEN_FINANCE) {
                scheduleRepository.markStatus(
                    id = item.id,
                    status = ScheduleStatus.PAID,
                    paidAtIso = Clock.System.now().toString(),
                )
            } else {
                markSchedulePaidUseCase(
                    scheduleItemId = item.id,
                    categoryId = categoryId,
                )
            }
        }
        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "paid")
            put("scheduleItemId", item.id)
            put("amountCents", item.amountCents)
            put("ledgerMode", ledgerMode.name)
            put("categoryId", categoryId)
        }
    }

    private suspend fun handleManageSubscription(arguments: JsonObject): JsonObject {
        val action = arguments.stringArg("action")?.trim()?.lowercase().orEmpty()
        val dryRun = arguments.boolArg("dryRun") == true
        return when (action) {
            "create" -> {
                val name = arguments.stringArg("name")?.trim().orEmpty()
                require(name.isNotEmpty()) { "name is required for action 'create'." }
                val amountCents = arguments.longArg("amountCents") ?: error("amountCents is required for action 'create'.")
                require(amountCents > 0L) { "amountCents must be positive." }
                val billingDay = (arguments.intArg("billingDay") ?: 10).coerceIn(1, 31)
                val category = resolveCategory(arguments.stringArg("categoryName"))
                val creditCardId = arguments.stringArg("creditCardId")?.trim()?.takeIf { it.isNotEmpty() }
                val startMonth = resolveMonth(arguments.stringArg("startMonth"))
                val endMonth = arguments.stringArg("endMonth")?.trim()?.takeIf { it.isNotEmpty() }?.let { resolveMonth(it) }
                val matchKeyword = arguments.stringArg("matchKeyword")?.trim()?.takeIf { it.isNotEmpty() }
                val id = "mcp-sub-${UUID.randomUUID()}"
                val billingMode =
                    if (creditCardId != null) SubscriptionBillingMode.CARD else SubscriptionBillingMode.AUTO
                if (!dryRun) {
                    subscriptionRepository.upsert(
                        Subscription(
                            id = id,
                            name = name,
                            amountCents = amountCents,
                            billingDay = billingDay,
                            categoryId = category.id,
                            active = true,
                            startYearMonth = startMonth,
                            endYearMonth = endMonth,
                            matchKeyword = matchKeyword,
                            billingMode = billingMode,
                            creditCardId = creditCardId,
                        ),
                    )
                }
                buildJsonObject {
                    put("status", if (dryRun) "dry_run" else "created")
                    put("id", id)
                    put("name", name)
                    put("amountCents", amountCents)
                    put("billingDay", billingDay)
                    put("categoryName", category.name)
                }
            }
            "update" -> {
                val existing = resolveSubscription(arguments)
                val newAmount = arguments.longArg("amountCents") ?: existing.amountCents
                require(newAmount > 0L) { "amountCents must be positive." }
                val newName = arguments.stringArg("name")?.trim()?.takeIf { it.isNotEmpty() } ?: existing.name
                val newBillingDay = (arguments.intArg("billingDay") ?: existing.billingDay).coerceIn(1, 31)
                val newCategoryId =
                    arguments.stringArg("categoryName")?.let { resolveCategory(it).id } ?: existing.categoryId
                val newEndMonth =
                    arguments.stringArg("endMonth")?.trim()?.takeIf { it.isNotEmpty() }?.let { resolveMonth(it) }
                        ?: existing.endYearMonth
                val newMatchKeyword =
                    arguments.stringArg("matchKeyword")?.trim()?.takeIf { it.isNotEmpty() }
                        ?: existing.matchKeyword
                val newCreditCardId =
                    arguments.stringArg("creditCardId")?.trim()?.takeIf { it.isNotEmpty() }
                        ?: existing.creditCardId
                val newBillingMode =
                    if (newCreditCardId != null) SubscriptionBillingMode.CARD else existing.billingMode
                if (!dryRun) {
                    subscriptionRepository.upsert(
                        existing.copy(
                            name = newName,
                            amountCents = newAmount,
                            billingDay = newBillingDay,
                            categoryId = newCategoryId,
                            endYearMonth = newEndMonth,
                            matchKeyword = newMatchKeyword,
                            creditCardId = newCreditCardId,
                            billingMode = newBillingMode,
                        ),
                    )
                }
                buildJsonObject {
                    put("status", if (dryRun) "dry_run" else "updated")
                    put("id", existing.id)
                    put("name", newName)
                    put("amountCents", newAmount)
                    put("billingDay", newBillingDay)
                }
            }
            "deactivate" -> {
                val existing = resolveSubscription(arguments)
                if (!dryRun) {
                    subscriptionRepository.deactivate(existing.id)
                }
                buildJsonObject {
                    put("status", if (dryRun) "dry_run" else "deactivated")
                    put("id", existing.id)
                    put("name", existing.name)
                }
            }
            else -> error("Invalid action '$action'. Expected 'create', 'update', or 'deactivate'.")
        }
    }

    private suspend fun resolveSubscription(arguments: JsonObject): Subscription {
        val id = arguments.stringArg("id")?.trim()?.takeIf { it.isNotEmpty() }
        val name = arguments.stringArg("name")?.trim()?.takeIf { it.isNotEmpty() }
        val all = subscriptionRepository.list()
        if (id != null) {
            return all.firstOrNull { it.id == id } ?: error("Subscription not found: $id")
        }
        if (name != null) {
            return all.firstOrNull { it.active && it.name.equals(name, ignoreCase = true) }
                ?: all.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: all.firstOrNull { it.active && it.name.contains(name, ignoreCase = true) }
                ?: error("Subscription not found: $name")
        }
        error("Either 'id' or 'name' is required.")
    }

    private suspend fun handleGetForecast12m(arguments: JsonObject): JsonObject {
        val startMonth = resolveMonth(arguments.stringArg("startMonth"))
        val cycleConfig = loadCycleConfig()
        val cycleStart = FinancialCycle.bounds(startMonth, cycleConfig).first
        val forecast =
            computeCashFlowForecast(
                fromDate = cycleStart,
                monthsAhead = 12,
                cycleConfig = cycleConfig,
                includeRecurringExpenses = loadLedgerMode() != LedgerMode.OPEN_FINANCE,
                includeRefundsAsIncome = loadIncludeRefundsAsIncome(),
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

    private suspend fun handleSimulateReplan(arguments: JsonObject): JsonObject {
        val month = resolveMonth(arguments.stringArg("month"))
        val cycleConfig = loadCycleConfig()
        val includeRefunds = loadIncludeRefundsAsIncome()
        val summary =
            computeMonthlySummary(
                yearMonth = month,
                cycleConfig = cycleConfig,
                includeRefundsAsIncome = includeRefunds,
            )
        val cycleStart = FinancialCycle.bounds(month, cycleConfig).first
        val forecast =
            computeCashFlowForecast(
                fromDate = cycleStart,
                monthsAhead = 12,
                cycleConfig = cycleConfig,
                includeRecurringExpenses = loadLedgerMode() != LedgerMode.OPEN_FINANCE,
                includeRefundsAsIncome = includeRefunds,
            )
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val cycleEnd = summary.cycleEndDate ?: LocalDate(month.year, month.month, 28)
        val remainingDays = (today.daysUntil(cycleEnd) + 1).coerceAtLeast(1)

        val scenario =
            ReplanScenario(
                extraExpenseCents = arguments.longArg("extraExpenseCents") ?: 0L,
                installments = arguments.intArg("installments") ?: 1,
                monthlyReductionCents = arguments.longArg("monthlyReductionCents") ?: 0L,
                extraIncomeCents = arguments.longArg("extraIncomeCents") ?: 0L,
            )
        val result =
            simulateReplan(
                summary = summary,
                forecast = forecast,
                scenario = scenario,
                remainingDaysInMonth = remainingDays,
            )
        return buildJsonObject {
            put("month", month.toString())
            put("currentMonthBaselineFreeCents", result.currentMonthBaselineFreeCents)
            put("currentMonthSimulatedFreeCents", result.currentMonthSimulatedFreeCents)
            put("baselineDailySafeCents", result.baselineDailySafeCents)
            put("simulatedDailySafeCents", result.simulatedDailySafeCents)
            result.tightestMonth?.let { tight ->
                put("tightestMonth", tight.yearMonth.toString())
                put("tightestMonthSimulatedFreeCents", tight.simulatedFreeCents)
            }
            put(
                "months",
                buildJsonArray {
                    result.months.take(6).forEach { m ->
                        add(
                            buildJsonObject {
                                put("month", m.yearMonth.toString())
                                put("baselineFreeCents", m.baselineFreeCents)
                                put("simulatedFreeCents", m.simulatedFreeCents)
                                put("deltaCents", m.deltaCents)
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
        val date = LocalDate.parse(arguments.stringArg("date")?.trim().orEmpty())
        val category = resolveCategory(arguments.stringArg("categoryName"))
        val paymentMethod =
            arguments.stringArg("paymentMethod")
                ?.trim()
                ?.uppercase()
                ?.let { raw -> PaymentMethod.entries.firstOrNull { it.name == raw } }
                ?: PaymentMethod.DEBIT
        val creditCardId = arguments.stringArg("creditCardId")?.trim()?.takeIf { it.isNotEmpty() }
        val notes = arguments.stringArg("notes")?.trim()?.takeIf { it.isNotEmpty() }
        val dryRun = arguments.boolArg("dryRun") == true
        val id = "mcp-exp-${UUID.randomUUID()}"

        if (!dryRun) {
            addOrUpdateExpense(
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
                ),
            )
        }

        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "created")
            put("id", id)
            put("title", title)
            put("amountCents", amountCents)
            put("date", date.toString())
            put("categoryName", category.name)
            put("paymentMethod", paymentMethod.name)
        }
    }

    private suspend fun handleUpdateExpense(arguments: JsonObject): JsonObject {
        val id = arguments.stringArg("id")?.trim().orEmpty()
        require(id.isNotEmpty()) { "id is required." }
        val existing = expenseRepository.getById(id) ?: error("Expense not found: $id")
        val newAmount = arguments.longArg("amountCents") ?: existing.amountCents
        require(newAmount > 0L) { "amountCents must be positive." }
        val newDate = arguments.stringArg("date")?.trim()?.let { LocalDate.parse(it) } ?: existing.occurredAt
        val newTitle = arguments.stringArg("title")?.trim()?.takeIf { it.isNotEmpty() } ?: existing.merchant
        val newNotes = arguments.stringArg("notes")?.trim()?.takeIf { it.isNotEmpty() } ?: existing.note
        val newCategoryId =
            arguments.stringArg("categoryName")?.let { resolveCategory(it).id } ?: existing.categoryId
        val newPaymentMethod =
            arguments.stringArg("paymentMethod")
                ?.trim()
                ?.uppercase()
                ?.let { raw -> PaymentMethod.entries.firstOrNull { it.name == raw } }
                ?: existing.paymentMethod
        val dryRun = arguments.boolArg("dryRun") == true

        val updated =
            existing.copy(
                occurredAt = newDate,
                amountCents = newAmount,
                categoryId = newCategoryId,
                merchant = newTitle,
                note = newNotes,
                paymentMethod = newPaymentMethod,
            )
        if (!dryRun) {
            addOrUpdateExpense(updated)
        }
        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "updated")
            put("id", updated.id)
            put("title", updated.displayDescription() ?: "")
            put("amountCents", updated.amountCents)
            put("date", updated.occurredAt.toString())
            put("categoryId", updated.categoryId)
            put("paymentMethod", updated.paymentMethod.name)
        }
    }

    private suspend fun handleDeleteExpense(arguments: JsonObject): JsonObject {
        val id = arguments.stringArg("id")?.trim().orEmpty()
        require(id.isNotEmpty()) { "id is required." }
        val existing = expenseRepository.getById(id) ?: error("Expense not found: $id")
        val dryRun = arguments.boolArg("dryRun") == true
        if (!dryRun) {
            deleteExpense(id)
        }
        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "deleted")
            put("id", id)
            put("title", existing.displayDescription() ?: "")
            put("amountCents", existing.amountCents)
        }
    }

    private suspend fun handleRecategorizeMerchant(arguments: JsonObject): JsonObject {
        val merchant = arguments.stringArg("merchant")?.trim().orEmpty()
        require(merchant.isNotEmpty()) { "merchant is required." }
        val normalized = merchant.lowercase()
        val category = resolveCategory(arguments.stringArg("categoryName"))
        val dryRun = arguments.boolArg("dryRun") == true
        val count =
            if (dryRun) {
                expenseRepository.countByNormalizedMerchant(normalized)
            } else {
                expenseRepository.updateCategoryForNormalizedMerchant(normalized, category.id)
            }
        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "updated")
            put("merchant", merchant)
            put("categoryName", category.name)
            put("affectedCount", count)
        }
    }

    private suspend fun handleAddIncome(arguments: JsonObject): JsonObject {
        val title = arguments.stringArg("title")?.trim().orEmpty()
        require(title.isNotEmpty()) { "title is required." }
        val amountCents = arguments.longArg("amountCents") ?: error("amountCents is required.")
        require(amountCents > 0L) { "amountCents must be positive." }
        val date = LocalDate.parse(arguments.stringArg("date")?.trim().orEmpty())
        val notes = arguments.stringArg("notes")?.trim()?.takeIf { it.isNotEmpty() }
        val description = if (notes != null) "$title — $notes" else title
        val dryRun = arguments.boolArg("dryRun") == true
        val id = "mcp-inc-${UUID.randomUUID()}"

        if (!dryRun) {
            incomeRepository.upsert(
                IncomeEntry(
                    id = id,
                    receivedAt = date,
                    amountCents = amountCents,
                    description = description,
                    createdAt = Clock.System.now(),
                ),
            )
        }

        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "created")
            put("id", id)
            put("title", title)
            put("amountCents", amountCents)
            put("date", date.toString())
        }
    }

    private suspend fun handleAddPlannedExpense(arguments: JsonObject): JsonObject {
        val name = arguments.stringArg("name")?.trim().orEmpty()
        require(name.isNotEmpty()) { "name is required." }
        val amountCents = arguments.longArg("amountCents") ?: error("amountCents is required.")
        require(amountCents > 0L) { "amountCents must be positive." }
        val dueDate = LocalDate.parse(arguments.stringArg("dueDate")?.trim().orEmpty())
        val category = resolveCategory(arguments.stringArg("categoryName"))
        val creditCardId = arguments.stringArg("creditCardId")?.trim()?.takeIf { it.isNotEmpty() }
        val notes = arguments.stringArg("notes")?.trim()?.takeIf { it.isNotEmpty() }
        val dryRun = arguments.boolArg("dryRun") == true
        val id = "mcp-plan-${UUID.randomUUID()}"

        if (!dryRun) {
            val now = Clock.System.now()
            plannedExpenseRepository.upsert(
                PlannedExpense(
                    id = id,
                    name = name,
                    amountCents = amountCents,
                    dueDate = dueDate,
                    categoryId = category.id,
                    note = notes,
                    active = true,
                    createdAt = now,
                    creditCardId = creditCardId,
                    isCardBillPartial = false,
                ),
            )
            scheduleRepository.upsert(
                PaymentScheduleItem(
                    id = "sched-$id",
                    kind = ScheduleKind.PLANNED,
                    refId = id,
                    categoryId = category.id,
                    dueDate = dueDate,
                    amountCents = amountCents,
                    status = ScheduleStatus.DUE,
                ),
            )
        }

        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "created")
            put("id", id)
            put("name", name)
            put("amountCents", amountCents)
            put("dueDate", dueDate.toString())
            put("categoryName", category.name)
        }
    }

    private suspend fun handleSetCardBillPartial(arguments: JsonObject): JsonObject {
        val cardId = arguments.stringArg("creditCardId")?.trim().orEmpty()
        require(cardId.isNotEmpty()) { "creditCardId is required." }
        val card = creditCardRepository.list().firstOrNull { it.id == cardId }
            ?: error("Credit card not found: $cardId")
        val amountCents = arguments.longArg("amountCents") ?: error("amountCents is required.")
        require(amountCents > 0L) { "amountCents must be positive." }
        val dueDate = LocalDate.parse(arguments.stringArg("dueDate")?.trim().orEmpty())
        val category = resolveCategory(arguments.stringArg("categoryName"))
        val dryRun = arguments.boolArg("dryRun") == true
        val id = "mcp-partial-$cardId-${dueDate.year}-${dueDate.month}"

        if (!dryRun) {
            plannedExpenseRepository.upsert(
                PlannedExpense(
                    id = id,
                    name = "Parcial ${card.name}",
                    amountCents = amountCents,
                    dueDate = dueDate,
                    categoryId = category.id,
                    note = "Open-bill partial set via MCP",
                    active = true,
                    createdAt = Clock.System.now(),
                    creditCardId = cardId,
                    isCardBillPartial = true,
                ),
            )
            scheduleRepository.upsert(
                PaymentScheduleItem(
                    id = "sched-$id",
                    kind = ScheduleKind.PLANNED,
                    refId = id,
                    categoryId = category.id,
                    dueDate = dueDate,
                    amountCents = amountCents,
                    status = ScheduleStatus.DUE,
                ),
            )
        }

        return buildJsonObject {
            put("status", if (dryRun) "dry_run" else "saved")
            put("id", id)
            put("creditCardId", cardId)
            put("creditCardName", card.name)
            put("amountCents", amountCents)
            put("dueDate", dueDate.toString())
            put("isCardBillPartial", true)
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
                        val url = "jdbc:sqlite:${dbPath.toAbsolutePath()}?foreign_keys=on&busy_timeout=5000"
                        val currentVersion = readUserVersion(dbPath)
                        val targetVersion = GystDatabase.Schema.version
                        val driver = JdbcSqliteDriver(url)
                        driver.execute(null, "PRAGMA journal_mode=WAL", 0)
                        driver.execute(null, "PRAGMA busy_timeout=5000", 0)
                        when {
                            currentVersion > targetVersion -> {
                                error(
                                    "Database schema $currentVersion is newer than supported schema $targetVersion.",
                                )
                            }
                            currentVersion <= 0L && (!Files.exists(dbPath) || Files.size(dbPath) == 0L) -> {
                                GystDatabase.Schema.create(driver)
                                driver.execute(null, "PRAGMA user_version = $targetVersion", 0)
                            }
                            currentVersion in 1L until targetVersion -> {
                                GystDatabase.Schema.migrate(driver, currentVersion, targetVersion)
                                driver.execute(null, "PRAGMA user_version = $targetVersion", 0)
                            }
                        }
                        return driver
                    }
                }
            return GystMcpBackend(driverFactory = factory, readOnly = readOnly)
        }

        private fun readUserVersion(dbPath: Path): Long {
            if (!Files.exists(dbPath) || Files.size(dbPath) == 0L) return 0L
            return runCatching {
                DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath()}").use { conn ->
                    conn.createStatement().use { st ->
                        st.executeQuery("PRAGMA user_version").use { rs ->
                            if (rs.next()) rs.getLong(1) else 0L
                        }
                    }
                }
            }.getOrDefault(0L)
        }
    }
}

private fun JsonObject.stringArg(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.intArg(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

private fun JsonObject.longArg(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull

private fun JsonObject.boolArg(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull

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

private fun boolProp(description: String): JsonObject =
    buildJsonObject {
        put("type", "boolean")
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
