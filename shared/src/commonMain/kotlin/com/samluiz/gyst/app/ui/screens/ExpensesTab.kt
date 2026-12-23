package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.CycleLifecycle
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.SubscriptionBillingMode
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.MerchantCleaner
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
import com.samluiz.gyst.domain.usecase.DetectedOpenFinanceInstallment
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.domain.usecase.NextCycleCardBillsPreview
import com.samluiz.gyst.domain.usecase.OpenCardBillSummary
import com.samluiz.gyst.presentation.BulkRecategorizePrompt
import com.samluiz.gyst.presentation.MainState
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

internal enum class ExpensesSection { DESPESAS, RECEITAS, ASSINATURAS, PARCELAMENTOS }

@Composable
internal fun DespesasTab(
    s: AppStrings,
    state: MainState,
    selectedSectionIndex: Int,
    onSelectedSectionChange: (Int) -> Unit,
    onLoadMoreExpenses: () -> Unit,
    onAddExpense: (Long, String, String?, Boolean, LocalDate?, PaymentMethod, String?) -> Unit,
    onAddPlannedExpense: (String, Long, LocalDate, String, String?, String?) -> Unit = { _, _, _, _, _, _ -> },
    onDeletePlannedExpense: (String) -> Unit = {},
    onSetCardBillPartial: (String, YearMonth, Long?) -> Unit = { _, _, _ -> },
    onMarkSchedulePaid: (String) -> Unit = {},
    onAddIncomeEntry: (String, Long, LocalDate, IncomeKind, YearMonth?) -> Unit,
    onUpdateIncomeEntry: (String, String, Long, LocalDate, IncomeKind, YearMonth?) -> Unit,
    onDeleteIncomeEntry: (String) -> Unit,
    onAddPlannedIncome: (String, Long, Boolean, Int, YearMonth, YearMonth?, String?) -> Unit = { _, _, _, _, _, _, _ -> },
    onUpdatePlannedIncome: (String, String, Long, Boolean, Int, YearMonth, YearMonth?, String?) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onUpdatePlannedIncomeForCycle: (String, YearMonth, Long) -> Unit = { _, _, _ -> },
    onMarkPlannedIncomeReceived: (String, YearMonth) -> Unit = { _, _ -> },
    onDeletePlannedIncome: (String) -> Unit = {},
    onAddCreditCard: (String, Int, Int, ((String) -> Unit)?) -> Unit,
    onAddCategory: (String, ((String) -> Unit)?) -> Unit,
    onUpdateCategory: (String, String, ((Boolean) -> Unit)?) -> Unit,
    onDeleteCategory: (String, ((Boolean, Long) -> Unit)?) -> Unit,
    onAddSubscription: (String, Long, Int, String, YearMonth?, String?, SubscriptionBillingMode, String?) -> Unit,
    onAddInstallment: (String, Long, Int, String, String?) -> Unit,
    onUpdateExpense: (String, Long, String, String?, Boolean, LocalDate?, PaymentMethod?, String?) -> Unit,
    onDeleteExpense: (String) -> Unit,
    onUpdateSubscription: (String, String, Long, Int, String, YearMonth?, String?, SubscriptionBillingMode, String?) -> Unit,
    onDeleteSubscription: (String) -> Unit,
    onUpdateInstallment: (String, String, Long, Int, String, String?) -> Unit,
    onDeleteInstallment: (String) -> Unit,
    onDuplicateExpense: (String) -> Unit,
    onDuplicateSubscription: (String) -> Unit,
    onDuplicateInstallment: (String) -> Unit,
    canImportFromImages: Boolean = true,
    canImportStatements: Boolean = true,
    initialCardFilter: String? = null,
    onConsumeInitialCardFilter: () -> Unit = {},
    pendingTransactionDetail: com.samluiz.gyst.presentation.PendingTransactionDetail? = null,
    onConsumePendingTransactionDetail: () -> Unit = {},
    onOpenImageImport: () -> Unit,
    onOpenStatementImport: () -> Unit,
    onOpenOpenFinance: () -> Unit = {},
    onApplyBulkRecategorization: () -> Unit = {},
    onDismissBulkRecategorization: () -> Unit = {},
    onAcceptDetectedInstallment: (DetectedOpenFinanceInstallment) -> Unit = {},
    onAcceptAllDetectedInstallments: () -> Unit = {},
    onDismissDetectedInstallment: (String) -> Unit = {},
    onIgnoreExpense: (String) -> Unit = {},
    onIgnoreIncome: (String) -> Unit = {},
    onToggleExpenseFixedRecurring: (String) -> Unit = {},
    onQuickChangeExpenseCategory: (String, String) -> Unit = { _, _ -> },
    onReclassifyHistorical: () -> Unit = {},
    onOpenNextCycleBills: (YearMonth) -> Unit = {},
) {
    val dialogs = remember { ExpenseDialogState() }
    val categoryById = remember(state.categories) { state.categories.associateBy { it.id } }
    val categoryIndexById = remember(state.categories) { state.categories.mapIndexed { idx, cat -> cat.id to idx }.toMap() }
    val cardById = remember(state.creditCards) { state.creditCards.associateBy { it.id } }
    val visibleSubscriptions = remember(state.subscriptions) { state.subscriptions.filter { it.active } }
    val visibleInstallments =
        remember(state.currentMonth, state.installments) {
            state.installments.filter {
                it.active && it.startYearMonth <= state.currentMonth && it.endYearMonth >= state.currentMonth
            }
        }
    val sections = remember { ExpensesSection.entries.toList() }
    val initialPage = selectedSectionIndex.coerceIn(0, sections.lastIndex)
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { sections.size })
    val pagerScope = rememberCoroutineScope()
    val section = sections[pagerState.currentPage]
    val isOpenFinanceMode = state.ledgerMode == LedgerMode.OPEN_FINANCE

    var rowMenuId by remember { mutableStateOf<String?>(null) }
    var addExpenseMenuExpanded by remember { mutableStateOf(false) }
    var showAddPlannedExpenseDialog by remember { mutableStateOf(false) }
    var showAddPlannedIncomeDialog by remember { mutableStateOf(false) }
    var editingPlannedIncome by remember { mutableStateOf<PlannedIncome?>(null) }
    var partialDialogBill by remember(state.currentMonth) { mutableStateOf<OpenCardBillSummary?>(null) }
    var activeConceptHelp by remember(state.currentMonth) { mutableStateOf<Pair<FinancialConcept, String?>?>(null) }
    var selectedCategoryFilter by remember { mutableStateOf<String?>(null) }
    var selectedCardFilter by remember { mutableStateOf<String?>(null) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var inspectingExpenseId by remember { mutableStateOf<String?>(null) }
    var inspectingIncomeId by remember { mutableStateOf<String?>(null) }
    var inspectingInstallmentId by remember { mutableStateOf<String?>(null) }
    var subscriptionsVisibleCount by remember { mutableStateOf(30) }
    var installmentsVisibleCount by remember { mutableStateOf(30) }
    val expensesListState = rememberLazyListState()
    val incomesListState = rememberLazyListState()
    val subscriptionsListState = rememberLazyListState()
    val installmentsListState = rememberLazyListState()

    LaunchedEffect(selectedSectionIndex) {
        val target = selectedSectionIndex.coerceIn(0, sections.lastIndex)
        if (target != pagerState.currentPage) {
            pagerState.scrollToPage(target)
        }
    }

    LaunchedEffect(initialCardFilter) {
        if (initialCardFilter != null) {
            selectedCardFilter = initialCardFilter
            onConsumeInitialCardFilter()
        }
    }

    LaunchedEffect(pendingTransactionDetail, state.expenses, state.incomes) {
        val pending = pendingTransactionDetail ?: return@LaunchedEffect
        when (pending.kind) {
            OpenFinanceEntityKind.EXPENSE -> {
                if (state.expenses.any { it.id == pending.targetId }) {
                    selectedCategoryFilter = null
                    selectedCardFilter = null
                    searchQuery = ""
                    if (pagerState.currentPage != ExpensesSection.DESPESAS.ordinal) {
                        pagerState.scrollToPage(ExpensesSection.DESPESAS.ordinal)
                    }
                    inspectingExpenseId = pending.targetId
                    onConsumePendingTransactionDetail()
                }
            }
            OpenFinanceEntityKind.INCOME -> {
                if (state.incomes.any { it.id == pending.targetId }) {
                    searchQuery = ""
                    if (pagerState.currentPage != ExpensesSection.RECEITAS.ordinal) {
                        pagerState.scrollToPage(ExpensesSection.RECEITAS.ordinal)
                    }
                    inspectingIncomeId = pending.targetId
                    onConsumePendingTransactionDetail()
                }
            }
            else -> onConsumePendingTransactionDetail()
        }
    }

    val normalizedQuery = searchQuery.trim().lowercase()
    val filteredExpenses =
        remember(state.expenses, selectedCategoryFilter, selectedCardFilter, normalizedQuery, categoryById, state.entityMetadata) {
            state.expenses.filter { exp ->
                val catOk = selectedCategoryFilter == null || exp.categoryId == selectedCategoryFilter
                val cardOk = selectedCardFilter == null || exp.creditCardId == selectedCardFilter
                if (!catOk || !cardOk) return@filter false
                if (normalizedQuery.isEmpty()) return@filter true
                val meta = state.metadataFor(OpenFinanceEntityKind.EXPENSE, exp.id)
                val searchable =
                    listOfNotNull(
                        exp.displayDescription(),
                        categoryById[exp.categoryId]?.name,
                        meta?.merchantName,
                        meta?.merchantBusinessName,
                        meta?.counterpartyName,
                        meta?.institutionName,
                        meta?.descriptionRaw,
                    ).joinToString(" ").lowercase()
                searchable.contains(normalizedQuery)
            }
        }

    val filteredIncomes =
        remember(state.incomes, normalizedQuery, state.entityMetadata) {
            if (normalizedQuery.isEmpty()) {
                state.incomes
            } else {
                state.incomes.filter { inc ->
                    val meta = state.metadataFor(OpenFinanceEntityKind.INCOME, inc.id)
                    listOfNotNull(
                        inc.description,
                        meta?.counterpartyName,
                        meta?.institutionName,
                        meta?.descriptionRaw,
                    ).joinToString(" ").lowercase().contains(normalizedQuery)
                }
            }
        }

    val hasActiveExpenseFilter = selectedCategoryFilter != null || selectedCardFilter != null || normalizedQuery.isNotEmpty()
    val expensesTotal =
        if (hasActiveExpenseFilter) {
            filteredExpenses.sumOf { it.amountCents }
        } else {
            state.summary?.spentTotalCents ?: state.expenses.sumOf { it.amountCents }
        }
    val incomesTotal = filteredIncomes.sumOf { it.amountCents }
    val subscriptionsTotal = visibleSubscriptions.sumOf { it.amountCents }
    val installmentsTotal = visibleInstallments.sumOf { it.monthlyAmountCents }
    val activeSectionTotal =
        when (section) {
            ExpensesSection.DESPESAS -> expensesTotal
            ExpensesSection.RECEITAS -> incomesTotal
            ExpensesSection.ASSINATURAS -> subscriptionsTotal
            ExpensesSection.PARCELAMENTOS -> installmentsTotal
        }
    val activeSectionCount =
        when (section) {
            ExpensesSection.DESPESAS -> filteredExpenses.size
            ExpensesSection.RECEITAS -> filteredIncomes.size
            ExpensesSection.ASSINATURAS -> visibleSubscriptions.size
            ExpensesSection.PARCELAMENTOS -> visibleInstallments.size
        }

    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage != selectedSectionIndex) {
            onSelectedSectionChange(pagerState.currentPage)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EditorialSectionTabStrip(
            sections = sections,
            selectedIndex = pagerState.currentPage,
            labelFor = { current ->
                when (current) {
                    ExpensesSection.DESPESAS -> s.expenses
                    ExpensesSection.RECEITAS -> s.ledger.inflows
                    ExpensesSection.ASSINATURAS -> s.v32.fixedShortTab
                    ExpensesSection.PARCELAMENTOS -> s.v31.installmentsShortTab
                }
            },
            onSelect = { idx -> pagerScope.launch { pagerState.animateScrollToPage(idx) } },
        )

        EditorialLedgerToolbar(
            s = s,
            section = section,
            totalCents = activeSectionTotal,
            itemCount = activeSectionCount,
            isPositiveTotal = section == ExpensesSection.RECEITAS,
            isOpenFinanceMode = isOpenFinanceMode,
            isSyncing = state.openFinance.isSyncing || state.openFinance.isConnecting,
            canReclassify = section == ExpensesSection.DESPESAS && state.expenses.isNotEmpty(),
            searchExpanded = searchExpanded,
            onToggleSearch = {
                searchExpanded = !searchExpanded
                if (!searchExpanded) searchQuery = ""
            },
            onReclassify = onReclassifyHistorical,
            onSync = onOpenOpenFinance,
            addExpenseMenuExpanded = addExpenseMenuExpanded,
            onDismissAddMenu = { addExpenseMenuExpanded = false },
            canImportFromImages = canImportFromImages,
            canImportStatements = canImportStatements,
            isOpenFinanceConfigured = state.openFinance.config.isConfigured,
            onAddPrimary = {
                when (section) {
                    ExpensesSection.DESPESAS ->
                        if (isOpenFinanceMode) {
                            showAddPlannedExpenseDialog = true
                        } else if (canImportFromImages || canImportStatements) {
                            addExpenseMenuExpanded = true
                        } else {
                            dialogs.showAddExpenseDialog = true
                        }
                    ExpensesSection.RECEITAS ->
                        if (isOpenFinanceMode) {
                            showAddPlannedIncomeDialog = true
                        } else {
                            dialogs.showAddIncomeDialog = true
                        }
                    ExpensesSection.ASSINATURAS -> dialogs.showAddSubscriptionDialog = true
                    ExpensesSection.PARCELAMENTOS -> dialogs.showAddInstallmentDialog = true
                }
            },
            onAddManualExpense = {
                addExpenseMenuExpanded = false
                dialogs.showAddExpenseDialog = true
            },
            onOpenOpenFinance = {
                addExpenseMenuExpanded = false
                onOpenOpenFinance()
            },
            onOpenStatementImport = {
                addExpenseMenuExpanded = false
                onOpenStatementImport()
            },
            onOpenImageImport = {
                addExpenseMenuExpanded = false
                onOpenImageImport()
            },
        )

        if (searchExpanded && (section == ExpensesSection.DESPESAS || section == ExpensesSection.RECEITAS)) {
            CompactInput(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = s.v32.searchPlaceholder,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { page ->
            when (sections[page]) {
                ExpensesSection.DESPESAS -> {
                    val plannedById =
                        remember(state.plannedExpenses) {
                            state.plannedExpenses.associateBy { it.id }
                        }
                    val installmentsById =
                        remember(state.installments) {
                            state.installments.filter { it.active }.associateBy { it.id }
                        }
                    val allProjectedItems =
                        remember(state.selectedMonthSchedules, plannedById, installmentsById, state.currentMonth) {
                            state.selectedMonthSchedules.mapNotNull { sched ->
                                if (sched.status != com.samluiz.gyst.domain.model.ScheduleStatus.DUE) return@mapNotNull null
                                when (sched.kind) {
                                    com.samluiz.gyst.domain.model.ScheduleKind.PLANNED -> {
                                        val planned = plannedById[sched.refId] ?: return@mapNotNull null
                                        if (planned.isCardBillPartial) return@mapNotNull null
                                        ProjectedLedgerItem(
                                            scheduleId = sched.id,
                                            title = planned.name,
                                            amountCents = sched.amountCents,
                                            dueDate = sched.dueDate,
                                            categoryId = sched.categoryId,
                                            creditCardId = planned.creditCardId,
                                            deletablePlannedId = planned.id,
                                        )
                                    }
                                    com.samluiz.gyst.domain.model.ScheduleKind.INSTALLMENT -> {
                                        val installment = installmentsById[sched.refId] ?: return@mapNotNull null
                                        val cardId = installment.creditCardId?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                                        val totalMonths =
                                            (
                                                (installment.endYearMonth.year - installment.startYearMonth.year) * 12 +
                                                    (installment.endYearMonth.month - installment.startYearMonth.month) + 1
                                            ).coerceAtLeast(1)
                                        val elapsed =
                                            (
                                                (state.currentMonth.year - installment.startYearMonth.year) * 12 +
                                                    (state.currentMonth.month - installment.startYearMonth.month) + 1
                                            ).coerceIn(1, totalMonths)
                                        ProjectedLedgerItem(
                                            scheduleId = sched.id,
                                            title = "${installment.name} $elapsed/$totalMonths",
                                            amountCents = sched.amountCents,
                                            dueDate = sched.dueDate,
                                            categoryId = sched.categoryId,
                                            creditCardId = cardId,
                                            deletablePlannedId = null,
                                        )
                                    }
                                    else -> null
                                }
                            }
                        }
                    val filteredProjectedItems =
                        remember(allProjectedItems, selectedCategoryFilter, selectedCardFilter, searchQuery, categoryById, cardById) {
                            val q = searchQuery.trim().lowercase()
                            allProjectedItems.filter { item ->
                                val matchesCategory = selectedCategoryFilter == null || item.categoryId == selectedCategoryFilter
                                val matchesCard = selectedCardFilter == null || item.creditCardId == selectedCardFilter
                                val matchesQuery =
                                    q.isBlank() ||
                                        item.title.lowercase().contains(q) ||
                                        (categoryById[item.categoryId]?.name?.lowercase()?.contains(q) == true) ||
                                        (item.creditCardId?.let { cardById[it]?.name?.lowercase()?.contains(q) } == true)
                                matchesCategory && matchesCard && matchesQuery
                            }
                        }
                    ExpensesSectionList(
                        s = s,
                        isOpenFinanceMode = isOpenFinanceMode,
                        hideInstallmentsBanner = isOpenFinanceMode && state.openFinance.config.autoImportWithoutReview,
                        allExpenses = state.expenses,
                        filteredExpenses = filteredExpenses,
                        allProjectedItems = allProjectedItems,
                        filteredProjectedItems = filteredProjectedItems,
                        openCardBills = state.openCardBills,
                        nextCycleCardBillsPreview = state.nextCycleCardBillsPreview,
                        onOpenNextCycleBills = onOpenNextCycleBills,
                        categoryById = categoryById,
                        categoryIndexById = categoryIndexById,
                        cardById = cardById,
                        creditCards = state.creditCards,
                        metadataFor = { id -> state.metadataFor(OpenFinanceEntityKind.EXPENSE, id) },
                        selectedCategoryFilter = selectedCategoryFilter,
                        onSelectCategoryFilter = { selectedCategoryFilter = it },
                        selectedCardFilter = selectedCardFilter,
                        onSelectCardFilter = { selectedCardFilter = it },
                        onEditCardBillPartial = { partialDialogBill = it },
                        onBillsHelpClick = {
                            val totalBills = state.openCardBills.sumOf { it.displayAmountCents }
                            val countBills = state.openCardBills.count { it.displayAmountCents > 0L }
                            val isPt = s.languageCode.equals("pt", ignoreCase = true)
                            val live =
                                if (isPt) {
                                    "Total nas faturas deste ciclo: ${formatBrl(totalBills)} ($countBills cartões com fatura)."
                                } else {
                                    "Total card bills in this cycle: ${formatBrl(totalBills)} ($countBills active cards)."
                                }
                            activeConceptHelp = FinancialConcept.MONTHLY_CARD_BILLS to live
                        },
                        bulkPrompt = state.bulkRecategorizePrompt,
                        onApplyBulkRecategorization = onApplyBulkRecategorization,
                        onDismissBulkRecategorization = onDismissBulkRecategorization,
                        detectedInstallments = state.detectedInstallments,
                        onAcceptDetectedInstallment = onAcceptDetectedInstallment,
                        onAcceptAllDetectedInstallments = onAcceptAllDetectedInstallments,
                        onDismissDetectedInstallment = onDismissDetectedInstallment,
                        hasMoreExpenses = state.hasMoreExpenses && !hasActiveExpenseFilter,
                        isLoadingMoreExpenses = state.isLoadingMoreExpenses,
                        onLoadMoreExpenses = onLoadMoreExpenses,
                        listState = expensesListState,
                        rowMenuId = rowMenuId,
                        onRowMenuChange = { rowMenuId = it },
                        onInspect = { inspectingExpenseId = it },
                        onEdit = { dialogs.editingExpenseId = it },
                        onDuplicate = onDuplicateExpense,
                        onDelete = onDeleteExpense,
                        onIgnore = onIgnoreExpense,
                        onMarkProjectedPaid = onMarkSchedulePaid,
                        onDeleteProjected = onDeletePlannedExpense,
                    )
                }
                ExpensesSection.RECEITAS -> {
                    val reconciledMap =
                        remember(state.reconciledPlannedIncomes) {
                            state.reconciledPlannedIncomes.associateBy { it.plannedIncome.id }
                        }
                    val matchingPlannedIncomes =
                        remember(state.plannedIncomes, state.currentMonth, normalizedQuery) {
                            state.plannedIncomes.filter { item ->
                                item.appliesToMonth(state.currentMonth) &&
                                    (
                                        normalizedQuery.isEmpty() ||
                                            item.name.lowercase().contains(normalizedQuery) ||
                                            item.note?.lowercase()?.contains(normalizedQuery) == true
                                    )
                            }
                        }
                    val pendingPlannedIncomes =
                        remember(matchingPlannedIncomes, reconciledMap, state.currentMonth) {
                            matchingPlannedIncomes.filter { item ->
                                val reconciled = reconciledMap[item.id]
                                if (reconciled != null) {
                                    !reconciled.isReceived
                                } else {
                                    !item.isReceivedForMonth(state.currentMonth)
                                }
                            }
                        }
                    val reconciledPlannedIncomes =
                        remember(matchingPlannedIncomes, reconciledMap, state.currentMonth) {
                            matchingPlannedIncomes.filter { item ->
                                val reconciled = reconciledMap[item.id]
                                reconciled?.isReceived == true || item.isReceivedForMonth(state.currentMonth)
                            }
                        }
                    IncomesSectionList(
                        s = s,
                        currentMonth = state.currentMonth,
                        cycleConfig = state.cycleConfig,
                        incomes = filteredIncomes,
                        plannedIncomes = pendingPlannedIncomes,
                        reconciledPlannedIncomes = reconciledPlannedIncomes,
                        summary = state.summary,
                        metadataFor = { id -> state.metadataFor(OpenFinanceEntityKind.INCOME, id) },
                        listState = incomesListState,
                        rowMenuId = rowMenuId,
                        onRowMenuChange = { rowMenuId = it },
                        onInspect = { inspectingIncomeId = it },
                        onEdit = { dialogs.editingIncomeId = it },
                        onDelete = onDeleteIncomeEntry,
                        onMarkPlannedIncomeReceived = { id -> onMarkPlannedIncomeReceived(id, state.currentMonth) },
                        onEditPlannedIncome = { editingPlannedIncome = it },
                        onDeletePlannedIncome = onDeletePlannedIncome,
                    )
                }
                ExpensesSection.ASSINATURAS ->
                    SubscriptionsSectionList(
                        s = s,
                        visibleSubscriptions = visibleSubscriptions,
                        categoryById = categoryById,
                        categoryIndexById = categoryIndexById,
                        cardById = cardById,
                        visibleCount = subscriptionsVisibleCount,
                        onLoadMore = { subscriptionsVisibleCount += 30 },
                        listState = subscriptionsListState,
                        rowMenuId = rowMenuId,
                        onRowMenuChange = { rowMenuId = it },
                        onEdit = { dialogs.editingSubscriptionId = it },
                        onDuplicate = onDuplicateSubscription,
                        onDelete = onDeleteSubscription,
                    )
                ExpensesSection.PARCELAMENTOS ->
                    InstallmentsSectionList(
                        s = s,
                        visibleInstallments = visibleInstallments,
                        currentMonth = state.currentMonth,
                        categoryById = categoryById,
                        categoryIndexById = categoryIndexById,
                        cardById = cardById,
                        metadataFor = { id -> state.metadataFor(OpenFinanceEntityKind.INSTALLMENT, id) },
                        visibleCount = installmentsVisibleCount,
                        onLoadMore = { installmentsVisibleCount += 30 },
                        listState = installmentsListState,
                        rowMenuId = rowMenuId,
                        onRowMenuChange = { rowMenuId = it },
                        onInspect = { inspectingInstallmentId = it },
                        onEdit = { dialogs.editingInstallmentId = it },
                        onDuplicate = onDuplicateInstallment,
                        onDelete = onDeleteInstallment,
                    )
            }
        }
    }

    inspectingExpenseId?.let { targetId ->
        val expense = state.expenses.firstOrNull { it.id == targetId }
        if (expense != null) {
            val expMeta = state.metadataFor(OpenFinanceEntityKind.EXPENSE, expense.id)
            val cleanExpTitle =
                MerchantCleaner.cleanDisplayTitle(
                    rawDescription = expMeta?.descriptionRaw ?: expense.displayDescription().orEmpty(),
                    merchantName = expMeta?.merchantName,
                    counterpartyName = expMeta?.counterpartyName,
                    merchantBusinessName = expMeta?.merchantBusinessName,
                ).ifBlank { expense.displayDescription().orEmpty() }
            val normExp = normalizeTransactionText(cleanExpTitle)
            val isTrackedAsFixed =
                normExp.isNotBlank() &&
                    visibleSubscriptions.any { sub ->
                        val candidates = listOfNotNull(sub.name, sub.matchKeyword).map(::normalizeTransactionText)
                        candidates.any { subNorm ->
                            subNorm == normExp || (normExp.length >= 4 && (subNorm.contains(normExp) || normExp.contains(subNorm)))
                        }
                    }
            ExpenseDetailDialog(
                s = s,
                expense = expense,
                category = categoryById[expense.categoryId],
                categories = state.categories,
                card = expense.creditCardId?.let { cardById[it] },
                metadata = expMeta,
                isOpenFinanceMode = isOpenFinanceMode,
                isTrackedAsFixed = isTrackedAsFixed,
                onToggleFixedRecurring = { onToggleExpenseFixedRecurring(expense.id) },
                onQuickChangeCategory = { newCatId -> onQuickChangeExpenseCategory(expense.id, newCatId) },
                onEdit = { dialogs.editingExpenseId = expense.id },
                onDuplicate = { onDuplicateExpense(expense.id) },
                onIgnore = if (isOpenFinanceMode) ({ onIgnoreExpense(expense.id) }) else null,
                onDelete = { onDeleteExpense(expense.id) },
                onDismiss = { inspectingExpenseId = null },
            )
        } else {
            inspectingExpenseId = null
        }
    }

    inspectingIncomeId?.let { targetId ->
        val income = state.incomes.firstOrNull { it.id == targetId }
        if (income != null) {
            IncomeDetailDialog(
                s = s,
                income = income,
                metadata = state.metadataFor(OpenFinanceEntityKind.INCOME, income.id),
                isOpenFinanceMode = isOpenFinanceMode,
                onEdit = { dialogs.editingIncomeId = income.id },
                onIgnore = if (isOpenFinanceMode) ({ onIgnoreIncome(income.id) }) else null,
                onDelete = { onDeleteIncomeEntry(income.id) },
                onDismiss = { inspectingIncomeId = null },
            )
        } else {
            inspectingIncomeId = null
        }
    }

    inspectingInstallmentId?.let { targetId ->
        val plan = state.installments.firstOrNull { it.id == targetId }
        if (plan != null) {
            InstallmentDetailDialog(
                s = s,
                plan = plan,
                category = categoryById[plan.categoryId],
                currentMonth = state.currentMonth,
                metadata = state.metadataFor(OpenFinanceEntityKind.INSTALLMENT, plan.id),
                onEdit = { dialogs.editingInstallmentId = plan.id },
                onDuplicate = { onDuplicateInstallment(plan.id) },
                onDelete = { onDeleteInstallment(plan.id) },
                onDismiss = { inspectingInstallmentId = null },
            )
        } else {
            inspectingInstallmentId = null
        }
    }

    if (showAddPlannedExpenseDialog) {
        AddPlannedExpenseDialog(
            s = s,
            categories = state.categories,
            creditCards = state.creditCards.filter { it.active },
            currentMonth = state.currentMonth,
            onDismiss = { showAddPlannedExpenseDialog = false },
            onSave = { name, amountCents, dueDate, categoryId, note, creditCardId ->
                onAddPlannedExpense(name, amountCents, dueDate, categoryId, note, creditCardId)
                showAddPlannedExpenseDialog = false
            },
        )
    }

    if (showAddPlannedIncomeDialog) {
        PlannedIncomeFormDialog(
            s = s,
            title = s.v38.plannedIncomeDialogTitle,
            submitLabel = s.save,
            currentMonth = state.currentMonth,
            onDismiss = { showAddPlannedIncomeDialog = false },
            onSave = { name, amountCents, recurringMonthly, expectedDay, startYearMonth, endYearMonth, note ->
                onAddPlannedIncome(name, amountCents, recurringMonthly, expectedDay, startYearMonth, endYearMonth, note)
                showAddPlannedIncomeDialog = false
            },
        )
    }

    editingPlannedIncome?.let { planned ->
        PlannedIncomeFormDialog(
            s = s,
            title = s.v38.editPlannedIncomeDialogTitle,
            submitLabel = s.save,
            currentMonth = state.currentMonth,
            initialName = planned.name,
            initialAmountCents = planned.amountForMonth(state.currentMonth).toString(),
            initialRecurringMonthly = planned.recurringMonthly,
            initialExpectedDay = planned.expectedDay.toString(),
            initialStartYearMonth = planned.startYearMonth,
            initialEndYearMonth = planned.endYearMonth,
            initialNote = planned.note.orEmpty(),
            allowCycleOverride = planned.recurringMonthly,
            onDismiss = { editingPlannedIncome = null },
            onSaveForCycleOnly = { amountCents ->
                onUpdatePlannedIncomeForCycle(planned.id, state.currentMonth, amountCents)
                editingPlannedIncome = null
            },
            onSave = { name, amountCents, recurringMonthly, expectedDay, startYearMonth, endYearMonth, note ->
                onUpdatePlannedIncome(
                    planned.id,
                    name,
                    amountCents,
                    recurringMonthly,
                    expectedDay,
                    startYearMonth,
                    endYearMonth,
                    note,
                )
                editingPlannedIncome = null
            },
        )
    }

    partialDialogBill?.let { bill ->
        CardBillPartialDialog(
            s = s,
            bill = bill,
            onDismiss = { partialDialogBill = null },
            onSave = { totalCents ->
                onSetCardBillPartial(bill.cardId, state.currentMonth, totalCents)
                partialDialogBill = null
            },
        )
    }

    activeConceptHelp?.let { (concept, liveCalculation) ->
        ConceptHelpDialog(
            s = s,
            concept = concept,
            liveCalculation = liveCalculation,
            onDismiss = { activeConceptHelp = null },
        )
    }

    ExpenseDialogs(
        s = s,
        state = state,
        dialogs = dialogs,
        onAddExpense = onAddExpense,
        onAddIncomeEntry = onAddIncomeEntry,
        onUpdateIncomeEntry = onUpdateIncomeEntry,
        onAddCreditCard = onAddCreditCard,
        onAddCategory = onAddCategory,
        onUpdateCategory = onUpdateCategory,
        onDeleteCategory = onDeleteCategory,
        onAddSubscription = onAddSubscription,
        onAddInstallment = onAddInstallment,
        onUpdateExpense = onUpdateExpense,
        onUpdateSubscription = onUpdateSubscription,
        onUpdateInstallment = onUpdateInstallment,
    )
}

@Composable
private fun EditorialSectionTabStrip(
    sections: List<ExpensesSection>,
    selectedIndex: Int,
    labelFor: (ExpensesSection) -> String,
    onSelect: (Int) -> Unit,
) {
    val palette = LocalGystPalette.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sections.forEachIndexed { index, current ->
                val selected = index == selectedIndex
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .clickable { onSelect(index) }
                            .padding(top = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = labelFor(current),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(0.75f)
                                .height(2.dp)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    RoundedCornerShape(1.dp),
                                ),
                    )
                }
            }
        }
        HairlineDivider(color = palette.hairline)
    }
}

@Composable
private fun EditorialLedgerToolbar(
    s: AppStrings,
    section: ExpensesSection,
    totalCents: Long,
    itemCount: Int,
    isPositiveTotal: Boolean,
    isOpenFinanceMode: Boolean,
    isSyncing: Boolean,
    canReclassify: Boolean,
    searchExpanded: Boolean,
    onToggleSearch: () -> Unit,
    onReclassify: () -> Unit,
    onSync: () -> Unit,
    addExpenseMenuExpanded: Boolean,
    onDismissAddMenu: () -> Unit,
    canImportFromImages: Boolean,
    canImportStatements: Boolean,
    isOpenFinanceConfigured: Boolean,
    onAddPrimary: () -> Unit,
    onAddManualExpense: () -> Unit,
    onOpenOpenFinance: () -> Unit,
    onOpenStatementImport: () -> Unit,
    onOpenImageImport: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = if (isPositiveTotal) "+ ${formatBrl(totalCents)}" else formatBrl(totalCents),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = if (isPositiveTotal) gystPositiveColor() else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = s.v32.itemsCountLabel.replace("{count}", itemCount.toString()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (section == ExpensesSection.DESPESAS || section == ExpensesSection.RECEITAS) {
                IconCompactButton(
                    icon = if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = s.ledger.searchExpenses,
                    compact = true,
                    subtle = true,
                    onClick = onToggleSearch,
                )
            }
            if (canReclassify) {
                IconCompactButton(
                    icon = Icons.Default.AutoFixHigh,
                    contentDescription = s.v32.reclassifyHistory,
                    compact = true,
                    subtle = true,
                    onClick = onReclassify,
                )
            }
            if (isOpenFinanceMode && (section == ExpensesSection.DESPESAS || section == ExpensesSection.RECEITAS)) {
                IconCompactButton(
                    icon = Icons.Default.Sync,
                    contentDescription = s.openFinance.syncNow,
                    compact = true,
                    subtle = true,
                    enabled = !isSyncing,
                    onClick = onSync,
                )
            }
            Box {
                IconCompactButton(
                    icon = Icons.Default.Add,
                    contentDescription = s.add,
                    compact = true,
                    subtle = true,
                    onClick = onAddPrimary,
                )
                DropdownMenu(
                    expanded = addExpenseMenuExpanded && section == ExpensesSection.DESPESAS && !isOpenFinanceMode,
                    onDismissRequest = onDismissAddMenu,
                ) {
                    DropdownMenuItem(
                        text = { Text(s.imageImportManualEntry) },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                        onClick = onAddManualExpense,
                    )
                    if (isOpenFinanceConfigured) {
                        DropdownMenuItem(
                            text = { Text(s.openFinance.menuEntry) },
                            leadingIcon = { Icon(Icons.Default.AccountBalance, contentDescription = null) },
                            onClick = onOpenOpenFinance,
                        )
                    }
                    if (canImportStatements) {
                        DropdownMenuItem(
                            text = { Text(s.statementImport.menuEntry) },
                            leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                            onClick = onOpenStatementImport,
                        )
                    }
                    if (canImportFromImages) {
                        DropdownMenuItem(
                            text = { Text(s.imageImportEntry) },
                            leadingIcon = { Icon(Icons.Default.AddPhotoAlternate, contentDescription = null) },
                            onClick = onOpenImageImport,
                        )
                    }
                }
            }
        }
    }
}

private data class ProjectedLedgerItem(
    val scheduleId: String,
    val title: String,
    val amountCents: Long,
    val dueDate: LocalDate,
    val categoryId: String,
    val creditCardId: String?,
    val deletablePlannedId: String?,
)

@Composable
private fun ExpensesSectionList(
    s: AppStrings,
    isOpenFinanceMode: Boolean,
    hideInstallmentsBanner: Boolean,
    allExpenses: List<Expense>,
    filteredExpenses: List<Expense>,
    allProjectedItems: List<ProjectedLedgerItem>,
    filteredProjectedItems: List<ProjectedLedgerItem>,
    openCardBills: List<OpenCardBillSummary>,
    nextCycleCardBillsPreview: NextCycleCardBillsPreview?,
    onOpenNextCycleBills: (YearMonth) -> Unit,
    categoryById: Map<String, Category>,
    categoryIndexById: Map<String, Int>,
    cardById: Map<String, CreditCard>,
    creditCards: List<CreditCard>,
    metadataFor: (String) -> OpenFinanceEntityMetadata?,
    selectedCategoryFilter: String?,
    onSelectCategoryFilter: (String?) -> Unit,
    selectedCardFilter: String?,
    onSelectCardFilter: (String?) -> Unit,
    onEditCardBillPartial: (OpenCardBillSummary) -> Unit = {},
    onBillsHelpClick: (() -> Unit)? = null,
    bulkPrompt: BulkRecategorizePrompt?,
    onApplyBulkRecategorization: () -> Unit,
    onDismissBulkRecategorization: () -> Unit,
    detectedInstallments: List<DetectedOpenFinanceInstallment>,
    onAcceptDetectedInstallment: (DetectedOpenFinanceInstallment) -> Unit,
    onAcceptAllDetectedInstallments: () -> Unit,
    onDismissDetectedInstallment: (String) -> Unit,
    hasMoreExpenses: Boolean,
    isLoadingMoreExpenses: Boolean,
    onLoadMoreExpenses: () -> Unit,
    listState: LazyListState,
    rowMenuId: String?,
    onRowMenuChange: (String?) -> Unit,
    onInspect: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onIgnore: (String) -> Unit,
    onMarkProjectedPaid: (String) -> Unit,
    onDeleteProjected: (String) -> Unit,
) {
    val palette = LocalGystPalette.current
    val activeCategoryIds =
        remember(allExpenses, allProjectedItems) {
            (allExpenses.map { it.categoryId } + allProjectedItems.map { it.categoryId }).distinct()
        }
    val activeCardIds =
        remember(allExpenses, allProjectedItems) {
            (allExpenses.mapNotNull { it.creditCardId } + allProjectedItems.mapNotNull { it.creditCardId }).distinct()
        }
    val sortedBills =
        remember(openCardBills) {
            openCardBills.sortedWith(compareByDescending<OpenCardBillSummary> { it.displayAmountCents }.thenBy { it.displayName })
        }
    var billsExpanded by remember { mutableStateOf(true) }
    val groupedExpenses =
        remember(filteredExpenses) {
            filteredExpenses.groupBy { it.occurredAt }
        }
    val groupedProjected =
        remember(filteredProjectedItems) {
            filteredProjectedItems.groupBy { it.dueDate }
        }
    val allDates =
        remember(groupedExpenses, groupedProjected) {
            (groupedExpenses.keys + groupedProjected.keys).distinct().sortedDescending()
        }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        bulkPrompt?.let { prompt ->
            val catName = categoryById[prompt.newCategoryId]?.name ?: s.category
            PanelCard(title = s.category, borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) {
                Text(
                    text =
                        s.v3.bulkRecategorizePrompt
                            .replace("{category}", catName)
                            .replace("{count}", prompt.matchingCount.toString())
                            .replace("{merchant}", prompt.merchantDisplay),
                    style = MaterialTheme.typography.bodySmall,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CompactPrimaryButton(
                        text = s.v3.applyToAll,
                        compact = true,
                        squared = true,
                        onClick = onApplyBulkRecategorization,
                    )
                    CompactPrimaryButton(
                        text = s.v3.onlyThisOne,
                        compact = true,
                        subtle = true,
                        onClick = onDismissBulkRecategorization,
                    )
                }
            }
        }

        if (!hideInstallmentsBanner && detectedInstallments.isNotEmpty()) {
            val topDetected = detectedInstallments.first()
            PanelCard(
                title = s.v3.detectedInstallmentsTitle,
                borderColor = palette.warning.copy(alpha = 0.45f),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${topDetected.name} • ${formatBrl(topDetected.monthlyAmountCents)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text =
                            s.v3.detectedInstallmentMeta
                                .replace("{cur}", topDetected.currentInstallment.toString())
                                .replace("{tot}", topDetected.totalInstallments.toString())
                                .replace("{rem}", topDetected.remainingInstallments.toString()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CompactPrimaryButton(
                        text = s.v3.addToForecast,
                        compact = true,
                        squared = true,
                        onClick = { onAcceptDetectedInstallment(topDetected) },
                    )
                    if (detectedInstallments.size > 1) {
                        CompactPrimaryButton(
                            text =
                                s.v31.trackAllInstallments.replace(
                                    "{count}",
                                    detectedInstallments.size.toString(),
                                ),
                            compact = true,
                            subtle = true,
                            squared = true,
                            onClick = onAcceptAllDetectedInstallments,
                        )
                    }
                    CompactPrimaryButton(
                        text = s.close,
                        compact = true,
                        subtle = true,
                        onClick = { onDismissDetectedInstallment(topDetected.key) },
                    )
                }
            }
        }

        if (activeCategoryIds.size > 1 || selectedCategoryFilter != null || activeCardIds.isNotEmpty() || selectedCardFilter != null) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(end = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppToggleChip(
                        selected = selectedCategoryFilter == null && selectedCardFilter == null,
                        onClick = {
                            onSelectCategoryFilter(null)
                            onSelectCardFilter(null)
                        },
                        text = s.ledger.allCategories,
                    )
                    creditCards.filter { it.id in activeCardIds || it.id == selectedCardFilter }.forEach { card ->
                        AppToggleChip(
                            selected = selectedCardFilter == card.id,
                            onClick = { onSelectCardFilter(if (selectedCardFilter == card.id) null else card.id) },
                            text = card.name,
                        )
                    }
                    activeCategoryIds.forEach { categoryId ->
                        val name = categoryById[categoryId]?.name ?: return@forEach
                        AppToggleChip(
                            selected = selectedCategoryFilter == categoryId,
                            onClick = { onSelectCategoryFilter(if (selectedCategoryFilter == categoryId) null else categoryId) },
                            text = name,
                        )
                    }
                }
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.CenterEnd)
                            .width(28.dp)
                            .height(34.dp)
                            .background(
                                brush =
                                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                                        colors =
                                            listOf(
                                                Color.Transparent,
                                                MaterialTheme.colorScheme.background,
                                            ),
                                    ),
                            ),
                )
            }
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f), state = listState) {
            if (sortedBills.isNotEmpty()) {
                item(key = "monthly-card-bills") {
                    MonthlyCardBillsBreakdownCard(
                        s = s,
                        bills = sortedBills,
                        selectedCardId = selectedCardFilter,
                        expanded = billsExpanded,
                        onToggleExpanded = { billsExpanded = !billsExpanded },
                        onSelectCard = { cardId ->
                            onSelectCardFilter(if (selectedCardFilter == cardId) null else cardId)
                        },
                        onEditPartial = onEditCardBillPartial,
                        onHelpClick = onBillsHelpClick,
                        nextCyclePreview = nextCycleCardBillsPreview,
                        onOpenNextCycleBills = onOpenNextCycleBills,
                    )
                }
            }
            if (allDates.isEmpty()) {
                item { EmptyListPlaceholder(s.noRecords) }
            } else {
                allDates.forEach { date ->
                    val dayItems = groupedExpenses[date].orEmpty()
                    val dayProjected = groupedProjected[date].orEmpty()
                    val daySubtotal = dayItems.sumOf { it.amountCents } + dayProjected.sumOf { it.amountCents }
                    val allCreditItems =
                        (dayItems.isNotEmpty() || dayProjected.isNotEmpty()) &&
                            dayItems.all { it.paymentMethod == PaymentMethod.CREDIT } &&
                            dayProjected.all { !it.creditCardId.isNullOrBlank() }
                    val hasDistinctPurchaseDate =
                        allCreditItems &&
                            dayItems.any { item ->
                                val purchaseDate = metadataFor(item.id)?.purchaseDate
                                purchaseDate != null && purchaseDate != date
                            }
                    item(key = "day-$date") {
                        DateGroupHeaderRow(
                            label =
                                formatExpenseDateGroupHeader(
                                    date = date,
                                    languageCode = s.languageCode,
                                    allCreditItems = allCreditItems,
                                    hasDistinctPurchaseDate = hasDistinctPurchaseDate,
                                    billDueSuffix = s.v32.billDueGroupSuffix,
                                ),
                            subtotalText = formatBrl(daySubtotal),
                            subtotalColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    itemsIndexed(dayProjected, key = { _, item -> "proj-${item.scheduleId}" }) { index, item ->
                        val catName = categoryById[item.categoryId]?.name ?: s.category
                        val cardName = item.creditCardId?.let { cardById[it]?.name }
                        val sourceLabel =
                            if (cardName != null) {
                                "${paymentMethodLabel(PaymentMethod.CREDIT, s)} ($cardName)"
                            } else {
                                s.v38.plannedExpenseNoCard
                            }
                        val catIndex = categoryIndexById[item.categoryId] ?: 0
                        val dotColor = palette.chartSeries[catIndex % palette.chartSeries.size]
                        EditorialProjectedLedgerRow(
                            title = item.title,
                            subtitle = "$catName • $sourceLabel",
                            amountText = formatBrl(item.amountCents),
                            dotColor = dotColor,
                            badgeLabel = s.v38.plannedTag,
                            s = s,
                            menuExpanded = rowMenuId == "proj-${item.scheduleId}",
                            onToggleMenu = {
                                val key = "proj-${item.scheduleId}"
                                onRowMenuChange(if (rowMenuId == key) null else key)
                            },
                            onDismissMenu = { onRowMenuChange(null) },
                            onMarkPaid = {
                                onRowMenuChange(null)
                                onMarkProjectedPaid(item.scheduleId)
                            },
                            onDelete =
                                item.deletablePlannedId?.let { plannedId ->
                                    {
                                        onRowMenuChange(null)
                                        onDeleteProjected(plannedId)
                                    }
                                },
                        )
                        if (index < dayProjected.lastIndex || dayItems.isNotEmpty()) {
                            HairlineDivider(color = palette.hairline.copy(alpha = 0.55f))
                        }
                    }
                    itemsIndexed(dayItems, key = { _, item -> item.id }) { index, item ->
                        val meta = metadataFor(item.id)
                        val rawDesc = item.displayDescription().orEmpty()
                        val cleanTitle =
                            MerchantCleaner.cleanDisplayTitle(
                                rawDescription = meta?.descriptionRaw ?: rawDesc,
                                merchantName = meta?.merchantName,
                                counterpartyName = meta?.counterpartyName,
                                merchantBusinessName = meta?.merchantBusinessName,
                            ).ifBlank { rawDesc.ifBlank { s.noDescription } }
                        val methodLabel = paymentMethodLabel(item.paymentMethod, s)
                        val cardSuffix =
                            item.creditCardId
                                ?.takeIf { item.paymentMethod == PaymentMethod.CREDIT }
                                ?.let { cardById[it]?.name }
                                ?.let { " ($it)" }
                                .orEmpty()
                        val bankSuffix =
                            meta?.institutionName
                                ?.takeIf { it.isNotBlank() && cardSuffix.isBlank() }
                                ?.let { " • $it" }
                                .orEmpty()
                        val purchaseHint =
                            meta?.purchaseDate
                                ?.takeIf { item.paymentMethod == PaymentMethod.CREDIT && it != item.occurredAt }
                                ?.let { pDate ->
                                    " • ${s.v32.purchasedOnShort.replace("{date}", formatLocalDateShort(pDate, s.languageCode))}"
                                }
                                .orEmpty()
                        val timeSuffix =
                            formatTransactionTimeShort(meta?.transactionDateTime)?.let { " • $it" }.orEmpty()
                        val categoryName = categoryById[item.categoryId]?.name ?: s.category
                        val subtitle =
                            "$categoryName • $methodLabel$cardSuffix$bankSuffix$purchaseHint$timeSuffix"
                        val catIndex = categoryIndexById[item.categoryId] ?: 0
                        val dotColor = palette.chartSeries[catIndex % palette.chartSeries.size]

                        EditorialLedgerRow(
                            title = cleanTitle,
                            subtitle = subtitle,
                            amountText = formatBrl(item.amountCents),
                            amountColor = MaterialTheme.colorScheme.onSurface,
                            dotColor = dotColor,
                            s = s,
                            menuExpanded = rowMenuId == item.id,
                            onRowClick = { onInspect(item.id) },
                            onToggleMenu = { onRowMenuChange(if (rowMenuId == item.id) null else item.id) },
                            onDismissMenu = { onRowMenuChange(null) },
                            onEdit = {
                                onRowMenuChange(null)
                                onEdit(item.id)
                            },
                            onDuplicate =
                                if (!isOpenFinanceMode) {
                                    {
                                        onRowMenuChange(null)
                                        onDuplicate(item.id)
                                    }
                                } else {
                                    null
                                },
                            onIgnore =
                                if (isOpenFinanceMode) {
                                    {
                                        onRowMenuChange(null)
                                        onIgnore(item.id)
                                    }
                                } else {
                                    null
                                },
                            onDelete = {
                                onRowMenuChange(null)
                                onDelete(item.id)
                            },
                        )
                        if (index < dayItems.lastIndex) {
                            HairlineDivider(color = palette.hairline.copy(alpha = 0.55f))
                        }
                    }
                }
                if (hasMoreExpenses) {
                    item(key = "load-more-expenses") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CompactPrimaryButton(
                                text = s.loadMore,
                                compact = true,
                                subtle = true,
                                squared = true,
                                loading = isLoadingMoreExpenses,
                                enabled = !isLoadingMoreExpenses,
                                onClick = onLoadMoreExpenses,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IncomesSectionList(
    s: AppStrings,
    currentMonth: YearMonth,
    cycleConfig: com.samluiz.gyst.domain.model.FinancialCycleConfig,
    incomes: List<IncomeEntry>,
    plannedIncomes: List<PlannedIncome>,
    reconciledPlannedIncomes: List<PlannedIncome> = emptyList(),
    summary: MonthlySummary?,
    metadataFor: (String) -> OpenFinanceEntityMetadata?,
    listState: LazyListState,
    rowMenuId: String?,
    onRowMenuChange: (String?) -> Unit,
    onInspect: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onMarkPlannedIncomeReceived: (String) -> Unit,
    onEditPlannedIncome: (PlannedIncome) -> Unit,
    onDeletePlannedIncome: (String) -> Unit,
) {
    val palette = LocalGystPalette.current
    val grouped =
        remember(incomes) {
            incomes.groupBy { it.receivedAt }
        }
    val groupedPlanned =
        remember(plannedIncomes, currentMonth, cycleConfig) {
            plannedIncomes.groupBy {
                FinancialAnalytics.resolveExpectedDateInCycle(currentMonth, cycleConfig, it.expectedDay)
            }
        }
    val allDates =
        remember(grouped, groupedPlanned) {
            (grouped.keys + groupedPlanned.keys).distinct().sortedDescending()
        }
    val plannedForStrip =
        when (summary?.cycleLifecycle) {
            CycleLifecycle.CLOSED -> summary.explicitPlannedIncomeCents ?: 0L
            null -> 0L
            else -> summary.plannedIncomeCents
        }
    val receivedForStrip =
        summary?.loggedIncomeCents
            ?: incomes.filter { it.kind != IncomeKind.REFUND }.sumOf { it.amountCents }
    val pendingForStrip = summary?.pendingIncomeCents ?: 0L
    val cycleTotalForStrip = summary?.totalIncomeCents ?: (receivedForStrip + pendingForStrip)
    LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
        if (plannedForStrip > 0L || pendingForStrip > 0L) {
            item(key = "inc-planned-strip") {
                val showReconciledStrip =
                    summary?.cycleLifecycle == CycleLifecycle.ACTIVE && pendingForStrip > 0L
                val delta = receivedForStrip - plannedForStrip
                val deltaColor =
                    when {
                        delta >= 0L -> palette.positive
                        summary?.cycleLifecycle == CycleLifecycle.CLOSED -> palette.negative
                        else -> MaterialTheme.colorScheme.primary
                    }
                val deltaLabel =
                    when {
                        delta > 0L -> "+${formatBrl(delta)}"
                        delta < 0L -> "-${formatBrl(kotlin.math.abs(delta))}"
                        else -> "100%"
                    }
                FlowRow(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${s.v38.incomesStripReceived}: ${formatBrl(receivedForStrip)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.positive,
                        fontWeight = FontWeight.Medium,
                    )
                    if (showReconciledStrip) {
                        Text(
                            text = "${s.v38.incomesStripPending}: +${formatBrl(pendingForStrip)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                        StatusPill(
                            label = "${s.v38.incomesStripCycleTotal}: ${formatBrl(cycleTotalForStrip)}",
                            accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            showDot = false,
                        )
                    } else {
                        Text(
                            text = "${s.v38.incomesStripPlanned}: ${formatBrl(plannedForStrip)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        StatusPill(label = deltaLabel, accentColor = deltaColor, showDot = false)
                    }
                }
                if (reconciledPlannedIncomes.isNotEmpty()) {
                    FlowRow(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        reconciledPlannedIncomes.forEach { item ->
                            Box(
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onEditPlannedIncome(item) },
                            ) {
                                StatusPill(
                                    label = "${item.name} • ${s.v38.plannedIncomeReconciledTag}",
                                    accentColor = palette.positive,
                                    showDot = false,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = palette.hairline)
            }
        }
        if (allDates.isEmpty()) {
            item { EmptyListPlaceholder(s.noRecords) }
        } else {
            allDates.forEach { date ->
                val dayItems = grouped[date].orEmpty()
                val dayPlanned = groupedPlanned[date].orEmpty()
                val daySubtotal =
                    dayItems.sumOf { it.amountCents } +
                        dayPlanned.sumOf { it.amountForMonth(currentMonth) }
                item(key = "inc-day-$date") {
                    DateGroupHeaderRow(
                        label = formatDateGroupHeader(date, s.languageCode),
                        subtotalText = "+ ${formatBrl(daySubtotal)}",
                        subtotalColor = palette.positive,
                    )
                }
                itemsIndexed(dayPlanned, key = { _, item -> "planned-inc-${item.id}" }) { index, item ->
                    val menuKey = "planned-inc-${item.id}"
                    val hasCycleOverride = currentMonth in item.monthAmountOverrides
                    val typeLabel =
                        when {
                            hasCycleOverride -> s.v38.plannedIncomeCycleAdjustedTag
                            item.recurringMonthly -> s.v38.plannedIncomeFixedLabel
                            else -> s.v38.plannedIncomeOneTimeLabel
                        }
                    val noteSuffix = item.note?.takeIf(String::isNotBlank)?.let { " • $it" }.orEmpty()
                    EditorialProjectedIncomeRow(
                        title = item.name,
                        subtitle = "$typeLabel$noteSuffix",
                        amountText = "+ ${formatBrl(item.amountForMonth(currentMonth))}",
                        badgeLabel = s.v38.plannedTag,
                        secondaryBadgeLabel = if (item.recurringMonthly) s.v38.plannedIncomeFixedTag else null,
                        s = s,
                        menuExpanded = rowMenuId == menuKey,
                        onToggleMenu = { onRowMenuChange(if (rowMenuId == menuKey) null else menuKey) },
                        onDismissMenu = { onRowMenuChange(null) },
                        onMarkReceived = {
                            onRowMenuChange(null)
                            onMarkPlannedIncomeReceived(item.id)
                        },
                        onEdit = {
                            onRowMenuChange(null)
                            onEditPlannedIncome(item)
                        },
                        onDelete = {
                            onRowMenuChange(null)
                            onDeletePlannedIncome(item.id)
                        },
                    )
                    if (index < dayPlanned.lastIndex || dayItems.isNotEmpty()) {
                        HairlineDivider(color = palette.hairline.copy(alpha = 0.55f))
                    }
                }
                itemsIndexed(dayItems, key = { _, item -> item.id }) { index, item ->
                    val meta = metadataFor(item.id)
                    val cleanTitle =
                        MerchantCleaner.cleanDisplayTitle(
                            rawDescription = meta?.descriptionRaw ?: item.description,
                            merchantName = meta?.merchantName,
                            counterpartyName = meta?.counterpartyName,
                            merchantBusinessName = meta?.merchantBusinessName,
                        ).ifBlank { item.description }
                    val bankSuffix = meta?.institutionName?.takeIf(String::isNotBlank)?.let { " • $it" }.orEmpty()
                    val timeSuffix =
                        formatTransactionTimeShort(meta?.transactionDateTime)?.let { " • $it" }.orEmpty()
                    val subtitle = "${incomeKindLabel(item.kind, s)}$bankSuffix$timeSuffix"
                    EditorialLedgerRow(
                        title = cleanTitle,
                        subtitle = subtitle,
                        amountText = "+ ${formatBrl(item.amountCents)}",
                        amountColor = palette.positive,
                        dotColor = palette.positive,
                        s = s,
                        menuExpanded = rowMenuId == item.id,
                        onRowClick = { onInspect(item.id) },
                        onToggleMenu = { onRowMenuChange(if (rowMenuId == item.id) null else item.id) },
                        onDismissMenu = { onRowMenuChange(null) },
                        onEdit = {
                            onRowMenuChange(null)
                            onEdit(item.id)
                        },
                        onDuplicate = null,
                        onDelete = {
                            onRowMenuChange(null)
                            onDelete(item.id)
                        },
                    )
                    if (index < dayItems.lastIndex) {
                        HairlineDivider(color = palette.hairline.copy(alpha = 0.55f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SubscriptionsSectionList(
    s: AppStrings,
    visibleSubscriptions: List<Subscription>,
    categoryById: Map<String, Category>,
    categoryIndexById: Map<String, Int>,
    cardById: Map<String, CreditCard>,
    visibleCount: Int,
    onLoadMore: () -> Unit,
    listState: LazyListState,
    rowMenuId: String?,
    onRowMenuChange: (String?) -> Unit,
    onEdit: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val palette = LocalGystPalette.current
    val items = visibleSubscriptions.take(visibleCount)
    LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
        if (items.isEmpty()) {
            item { EmptyListPlaceholder(s.noRecords) }
        } else {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                val catName = categoryById[item.categoryId]?.name ?: s.category
                val catIndex = categoryIndexById[item.categoryId] ?: 0
                val dotColor = palette.chartSeries[catIndex % palette.chartSeries.size]
                val billingSourceSuffix =
                    when (item.billingMode) {
                        SubscriptionBillingMode.AUTO -> ""
                        SubscriptionBillingMode.ACCOUNT -> " • ${s.v38.plannedExpenseNoCard}"
                        SubscriptionBillingMode.CARD ->
                            item.creditCardId?.let { cardById[it]?.name }?.let { " • $it" }.orEmpty()
                    }
                val endSuffix =
                    item.endYearMonth?.let { endYm ->
                        " • ${s.v32.subscriptionEndsLabel.replace("{month}", formatYearMonthHuman(endYm, s.languageCode))}"
                    }.orEmpty()
                val keywordSuffix =
                    item.matchKeyword
                        ?.takeIf { it.isNotBlank() && !it.equals(item.name, ignoreCase = true) }
                        ?.let { " • \"$it\"" }
                        .orEmpty()
                EditorialLedgerRow(
                    title = item.name,
                    subtitle = "$catName • ${s.ledger.billingDay} ${item.billingDay}$billingSourceSuffix$endSuffix$keywordSuffix",
                    amountText = formatBrl(item.amountCents),
                    amountColor = MaterialTheme.colorScheme.onSurface,
                    dotColor = dotColor,
                    s = s,
                    menuExpanded = rowMenuId == item.id,
                    onRowClick = { onEdit(item.id) },
                    onToggleMenu = { onRowMenuChange(if (rowMenuId == item.id) null else item.id) },
                    onDismissMenu = { onRowMenuChange(null) },
                    onEdit = {
                        onRowMenuChange(null)
                        onEdit(item.id)
                    },
                    onDuplicate = {
                        onRowMenuChange(null)
                        onDuplicate(item.id)
                    },
                    onDelete = {
                        onRowMenuChange(null)
                        onDelete(item.id)
                    },
                )
                if (index < items.lastIndex) {
                    HairlineDivider(color = palette.hairline.copy(alpha = 0.55f))
                }
            }
            if (visibleSubscriptions.size > visibleCount) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CompactPrimaryButton(
                            text = s.loadMore,
                            compact = true,
                            subtle = true,
                            squared = true,
                            onClick = onLoadMore,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InstallmentsSectionList(
    s: AppStrings,
    visibleInstallments: List<InstallmentPlan>,
    currentMonth: YearMonth,
    categoryById: Map<String, Category>,
    categoryIndexById: Map<String, Int>,
    cardById: Map<String, CreditCard> = emptyMap(),
    metadataFor: (String) -> OpenFinanceEntityMetadata?,
    visibleCount: Int,
    onLoadMore: () -> Unit,
    listState: LazyListState,
    rowMenuId: String?,
    onRowMenuChange: (String?) -> Unit,
    onInspect: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val palette = LocalGystPalette.current
    val items = visibleInstallments.take(visibleCount)
    val totalRemainingDebtCents =
        remember(visibleInstallments, currentMonth) {
            visibleInstallments.sumOf { item ->
                val remainingMonths =
                    ((item.endYearMonth.year - currentMonth.year) * 12 + (item.endYearMonth.month - currentMonth.month) + 1)
                        .coerceAtLeast(0)
                item.monthlyAmountCents * remainingMonths.toLong()
            }
        }
    val nextReliefMilestone =
        remember(visibleInstallments, currentMonth) {
            visibleInstallments
                .map { it.endYearMonth.plusMonths(1) to it.monthlyAmountCents }
                .filter { (reliefMonth, _) -> reliefMonth > currentMonth }
                .groupBy({ it.first }, { it.second })
                .mapValues { it.value.sum() }
                .minByOrNull { it.key }
        }
    LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
        if (visibleInstallments.isNotEmpty()) {
            item(key = "installments-summary-header") {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text =
                                s.v38.installmentsRemainingDebt.replace(
                                    "{amount}",
                                    formatBrl(totalRemainingDebtCents),
                                ),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val reliefText =
                            nextReliefMilestone?.let { (month, freedCents) ->
                                s.v38.installmentsNextRelief
                                    .replace("{month}", formatYearMonthHuman(month, s.languageCode))
                                    .replace("{amount}", formatBrl(freedCents))
                            } ?: s.v38.installmentsNoUpcomingRelief
                        Text(
                            text = reliefText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (nextReliefMilestone != null) palette.positive else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (items.isEmpty()) {
            item { EmptyListPlaceholder(s.noRecords) }
        } else {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                val meta = metadataFor(item.id)
                val totalMonths =
                    ((item.endYearMonth.year - item.startYearMonth.year) * 12 + (item.endYearMonth.month - item.startYearMonth.month) + 1)
                        .coerceAtLeast(1)
                val elapsedMonths =
                    ((currentMonth.year - item.startYearMonth.year) * 12 + (currentMonth.month - item.startYearMonth.month) + 1)
                        .coerceIn(1, totalMonths)
                val progress = (elapsedMonths.toFloat() / totalMonths.toFloat()).coerceIn(0f, 1f)
                val range =
                    "${formatYearMonthHuman(item.startYearMonth, s.languageCode)} → " +
                        formatYearMonthHuman(item.endYearMonth, s.languageCode)
                val cardLabel =
                    item.creditCardId?.let { cardById[it]?.name }?.takeIf(String::isNotBlank)
                        ?: meta?.institutionName?.takeIf(String::isNotBlank)
                val bankSuffix = cardLabel?.let { " • $it" }.orEmpty()
                val catIndex = categoryIndexById[item.categoryId] ?: 0
                val dotColor = palette.chartSeries[catIndex % palette.chartSeries.size]

                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { onInspect(item.id) }
                            .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    EditorialLedgerRow(
                        title = item.name,
                        subtitle = "$elapsedMonths/$totalMonths • $range$bankSuffix",
                        amountText = formatBrl(item.monthlyAmountCents),
                        amountColor = MaterialTheme.colorScheme.onSurface,
                        dotColor = dotColor,
                        s = s,
                        menuExpanded = rowMenuId == item.id,
                        onRowClick = { onInspect(item.id) },
                        onToggleMenu = { onRowMenuChange(if (rowMenuId == item.id) null else item.id) },
                        onDismissMenu = { onRowMenuChange(null) },
                        onEdit = {
                            onRowMenuChange(null)
                            onEdit(item.id)
                        },
                        onDuplicate = {
                            onRowMenuChange(null)
                            onDuplicate(item.id)
                        },
                        onDelete = {
                            onRowMenuChange(null)
                            onDelete(item.id)
                        },
                    )
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 40.dp).height(3.dp).clip(RoundedCornerShape(2.dp)),
                        color = dotColor,
                        trackColor = palette.hairline,
                    )
                }
                if (index < items.lastIndex) {
                    HairlineDivider(color = palette.hairline.copy(alpha = 0.55f))
                }
            }
            if (visibleInstallments.size > visibleCount) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CompactPrimaryButton(
                            text = s.loadMore,
                            compact = true,
                            subtle = true,
                            squared = true,
                            onClick = onLoadMore,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DateGroupHeaderRow(
    label: String,
    subtotalText: String,
    subtotalColor: Color,
) {
    val palette = LocalGystPalette.current
    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = subtotalText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = subtotalColor,
            )
        }
        HairlineDivider(modifier = Modifier.padding(top = 4.dp), color = palette.hairline)
    }
}

@Composable
private fun EditorialLedgerRow(
    title: String,
    subtitle: String,
    amountText: String,
    amountColor: Color,
    dotColor: Color,
    s: AppStrings,
    menuExpanded: Boolean,
    onRowClick: () -> Unit,
    onToggleMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: (() -> Unit)?,
    onDelete: () -> Unit,
    onIgnore: (() -> Unit)? = null,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onRowClick)
                .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            amountText,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = amountColor,
        )
        Box {
            IconCompactButton(
                onClick = onToggleMenu,
                icon = Icons.Default.MoreVert,
                contentDescription = s.settings,
                compact = true,
                subtle = true,
            )
            DropdownMenu(expanded = menuExpanded, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(text = { Text(s.edit) }, onClick = onEdit)
                if (onDuplicate != null) {
                    DropdownMenuItem(text = { Text(s.duplicate) }, onClick = onDuplicate)
                }
                if (onIgnore != null) {
                    DropdownMenuItem(text = { Text(s.v3.ignoreTransaction) }, onClick = onIgnore)
                }
                DropdownMenuItem(text = { Text(s.delete) }, onClick = onDelete)
            }
        }
    }
}

@Composable
private fun MonthlyCardBillsBreakdownCard(
    s: AppStrings,
    bills: List<OpenCardBillSummary>,
    selectedCardId: String?,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectCard: (String) -> Unit,
    onEditPartial: (OpenCardBillSummary) -> Unit = {},
    onHelpClick: (() -> Unit)? = null,
    nextCyclePreview: NextCycleCardBillsPreview? = null,
    onOpenNextCycleBills: (YearMonth) -> Unit = {},
) {
    val palette = LocalGystPalette.current
    val sorted =
        remember(bills) {
            bills.sortedWith(
                compareByDescending<OpenCardBillSummary> { it.displayAmountCents }
                    .thenByDescending { it.liveBalanceCents ?: 0L }
                    .thenBy { it.displayName },
            )
        }
    val nonZeroBills = remember(sorted) { sorted.filter { it.displayAmountCents > 0L } }
    val totalCents = remember(nonZeroBills) { nonZeroBills.sumOf { it.displayAmountCents } }
    if (sorted.isEmpty()) return

    PanelCard(
        title = s.v32.monthlyBillsTitle,
        icon = Icons.Default.CreditCard,
        modifier = Modifier.padding(bottom = 6.dp),
        onHelpClick = onHelpClick,
        helpContentDescription = s.help.howItWorksA11y,
        headerTrailing = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable(onClick = onToggleExpanded),
            ) {
                Text(
                    text = formatBrl(totalCents),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
    ) {
        if (totalCents > 0L) {
            // Proportional multi-segment distribution bar across cards with bill activity
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.hairline),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                nonZeroBills.forEachIndexed { idx, bill ->
                    val weight = (bill.displayAmountCents.toFloat() / totalCents.toFloat()).coerceAtLeast(0.03f)
                    val segColor = palette.chartSeries[idx % palette.chartSeries.size]
                    val dimmed = selectedCardId != null && selectedCardId != bill.cardId
                    Box(
                        modifier =
                            Modifier
                                .weight(weight)
                                .fillMaxHeight()
                                .background(if (dimmed) segColor.copy(alpha = 0.28f) else segColor),
                    )
                }
            }
        }

        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                sorted.forEachIndexed { idx, bill ->
                    val hasAmount = bill.displayAmountCents > 0L
                    val segColor =
                        if (hasAmount) {
                            palette.chartSeries[idx % palette.chartSeries.size]
                        } else if (bill.hasUnexplainedOpenBalance) {
                            palette.warning
                        } else {
                            palette.hairline
                        }
                    val sharePct =
                        if (hasAmount && totalCents > 0L) {
                            ((bill.displayAmountCents * 100L) / totalCents).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                    val isSelected = selectedCardId == bill.cardId
                    val datesLabel =
                        buildList {
                            bill.closingDate?.let {
                                add(s.v32.billClosesOn.replace("{date}", formatLocalDateShort(it, s.languageCode)))
                            }
                            bill.dueDate?.let {
                                add(s.v32.billDueOn.replace("{date}", formatLocalDateShort(it, s.languageCode)))
                            }
                        }.joinToString(" • ").ifBlank { s.v32.billNoStatementYet }

                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .border(
                                    width = if (isSelected) 1.dp else 0.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable { onSelectCard(bill.cardId) }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(segColor),
                            )
                            BankBrandBadge(
                                brandId = null,
                                institutionName = bill.institutionName ?: bill.cardName,
                                size = 20.dp,
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = bill.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color =
                                        if (hasAmount || bill.hasUnexplainedOpenBalance) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = datesLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = formatBrl(bill.displayAmountCents),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color =
                                        if (hasAmount) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                )
                                if (hasAmount) {
                                    val statusText =
                                        when {
                                            bill.isPaid -> s.v32.billStatusPaid
                                            bill.isClosed -> s.v38.billStatusClosed
                                            bill.hasManualPartial -> s.v38.billStatusPartial
                                            bill.isProjected -> s.v32.billStatusForecast
                                            else -> s.v32.billStatusOpen
                                        }
                                    val statusColor =
                                        when {
                                            bill.isPaid -> palette.positive
                                            bill.isClosed -> MaterialTheme.colorScheme.onSurfaceVariant
                                            bill.hasManualPartial -> palette.warning
                                            bill.isProjected -> MaterialTheme.colorScheme.primary
                                            else -> palette.warning
                                        }
                                    Text(
                                        text = "$statusText • $sharePct%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColor,
                                    )
                                } else {
                                    Text(
                                        text = "0%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        // Compact universal limit radar + 1-tap partial action on unclosed open bills
                        val limitRatio = bill.limitUsedRatio
                        val limitPct = bill.limitUsedPercent
                        val limitCents = bill.creditLimitCents
                        if ((limitRatio != null && limitPct != null && limitCents != null) || bill.canSetManualPartial) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 35.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (limitRatio != null && limitPct != null && limitCents != null) {
                                    val usedCents = bill.liveBalanceCents ?: 0L
                                    val radarAccent =
                                        when {
                                            bill.hasUnexplainedOpenBalance || limitPct >= 80 -> palette.warning
                                            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                        }
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .width(34.dp)
                                                    .height(3.dp)
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(palette.hairline),
                                        ) {
                                            if (limitRatio > 0f) {
                                                Box(
                                                    modifier =
                                                        Modifier
                                                            .fillMaxWidth(limitRatio.coerceIn(0.05f, 1f))
                                                            .fillMaxHeight()
                                                            .background(radarAccent),
                                                )
                                            }
                                        }
                                        Text(
                                            text =
                                                s.v38.cardLimitRadarShort
                                                    .replace("{used}", formatCompactLimitBrl(usedCents))
                                                    .replace("{limit}", formatCompactLimitBrl(limitCents))
                                                    .replace("{pct}", limitPct.toString()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color =
                                                if (bill.hasUnexplainedOpenBalance) {
                                                    palette.warning
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    Box(modifier = Modifier.weight(1f))
                                }
                                if (bill.canSetManualPartial) {
                                    val actionLabel =
                                        if (bill.hasManualPartial) s.v38.cardEditPartialAction else s.v38.cardPartialAction
                                    val actionColor =
                                        if (bill.hasUnexplainedOpenBalance || bill.hasManualPartial) {
                                            palette.warning
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        }
                                    Text(
                                        text = actionLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = actionColor,
                                        modifier =
                                            Modifier
                                                .padding(start = 8.dp)
                                                .clickable { onEditPartial(bill) },
                                    )
                                }
                            }
                        }
                    }
                    if (idx < sorted.lastIndex) {
                        HairlineDivider(color = palette.hairline.copy(alpha = 0.5f))
                    }
                }
            }
        }
        nextCyclePreview?.let { preview ->
            NextCycleCardBillsPreviewRow(
                s = s,
                preview = preview,
                onClick = { onOpenNextCycleBills(preview.cycleMonth) },
            )
        }
    }
}

@Composable
internal fun NextCycleCardBillsPreviewRow(
    s: AppStrings,
    preview: NextCycleCardBillsPreview,
    onClick: () -> Unit,
) {
    val palette = LocalGystPalette.current
    val monthLabel = formatYearMonthHuman(preview.cycleMonth, s.languageCode)
    val title = s.v32.nextCycleBillsPreviewTitle.replace("{month}", monthLabel)
    val metaTemplate =
        if (preview.activeCardsCount == 1) {
            s.v32.nextCycleBillsPreviewMetaSingular
        } else {
            s.v32.nextCycleBillsPreviewMeta
        }
    val meta = metaTemplate.replace("{count}", preview.activeCardsCount.toString())
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = s.v32.nextCycleBillsPreviewBadge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatBrl(preview.totalCents),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun androidx.compose.foundation.lazy.LazyItemScope.EmptyListPlaceholder(text: String) {
    Box(modifier = Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun EditorialProjectedLedgerRow(
    title: String,
    subtitle: String,
    amountText: String,
    dotColor: Color,
    badgeLabel: String,
    s: AppStrings,
    menuExpanded: Boolean,
    onToggleMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onMarkPaid: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val palette = LocalGystPalette.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleMenu)
                .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .border(width = 1.5.dp, color = dotColor, shape = CircleShape),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(palette.warning.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.warning,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = amountText,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box {
            IconCompactButton(
                onClick = onToggleMenu,
                icon = Icons.Default.MoreVert,
                contentDescription = s.settings,
                compact = true,
                subtle = true,
            )
            DropdownMenu(expanded = menuExpanded, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(text = { Text(s.v38.markAlreadyPaid) }, onClick = onMarkPaid)
                if (onDelete != null) {
                    DropdownMenuItem(text = { Text(s.delete) }, onClick = onDelete)
                }
            }
        }
    }
}

@Composable
private fun EditorialProjectedIncomeRow(
    title: String,
    subtitle: String,
    amountText: String,
    badgeLabel: String,
    secondaryBadgeLabel: String?,
    s: AppStrings,
    menuExpanded: Boolean,
    onToggleMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onMarkReceived: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalGystPalette.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleMenu)
                .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .border(width = 1.5.dp, color = palette.positive, shape = CircleShape),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(palette.positive.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.positive,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                if (secondaryBadgeLabel != null) {
                    Box(
                        modifier =
                            Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = secondaryBadgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = amountText,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = palette.positive.copy(alpha = 0.82f),
        )
        Box {
            IconCompactButton(
                onClick = onToggleMenu,
                icon = Icons.Default.MoreVert,
                contentDescription = s.settings,
                compact = true,
                subtle = true,
            )
            DropdownMenu(expanded = menuExpanded, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(text = { Text(s.v38.markAlreadyPaid) }, onClick = onMarkReceived)
                DropdownMenuItem(text = { Text(s.edit) }, onClick = onEdit)
                DropdownMenuItem(text = { Text(s.delete) }, onClick = onDelete)
            }
        }
    }
}

@Composable
private fun AddPlannedExpenseDialog(
    s: AppStrings,
    categories: List<Category>,
    creditCards: List<CreditCard> = emptyList(),
    currentMonth: YearMonth,
    onDismiss: () -> Unit,
    onSave: (String, Long, LocalDate, String, String?, String?) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var dayText by remember { mutableStateOf("10") }
    var selectedCategoryId by remember(categories) { mutableStateOf(categories.firstOrNull()?.id.orEmpty()) }
    var selectedCreditCardId by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AppDialog(
        title = s.v38.addPlannedExpenseTitle,
        onClose = onDismiss,
        closeLabel = s.close,
        onDismissRequest = onDismiss,
    ) {
        Text(
            text = s.v38.plannedExpenseHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CompactInput(
            value = name,
            onValueChange = {
                name = it
                error = null
            },
            label = s.description,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactInput(
                value = amountText,
                onValueChange = {
                    amountText = it
                    error = null
                },
                label = s.amount,
                modifier = Modifier.weight(1.4f),
            )
            CompactInput(
                value = dayText,
                onValueChange = { dayText = it.filter(Char::isDigit).take(2) },
                label = if (s.languageCode == "pt") "Dia" else "Day",
                modifier = Modifier.weight(0.8f),
            )
        }
        if (categories.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(categories, key = { it.id }) { cat ->
                    CompactPrimaryButton(
                        text = cat.name,
                        compact = true,
                        subtle = cat.id != selectedCategoryId,
                        squared = true,
                        onClick = { selectedCategoryId = cat.id },
                    )
                }
            }
        }
        if (creditCards.isNotEmpty()) {
            Text(
                text = s.v38.plannedExpenseCardLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "no-card") {
                    CompactPrimaryButton(
                        text = s.v38.plannedExpenseNoCard,
                        compact = true,
                        subtle = selectedCreditCardId != null,
                        squared = true,
                        onClick = { selectedCreditCardId = null },
                    )
                }
                items(creditCards, key = { it.id }) { card ->
                    CompactPrimaryButton(
                        text = card.name,
                        compact = true,
                        subtle = card.id != selectedCreditCardId,
                        squared = true,
                        onClick = {
                            selectedCreditCardId = card.id
                            dayText = card.dueDay.coerceIn(1, 28).toString()
                        },
                    )
                }
            }
        }
        CompactInput(
            value = note,
            onValueChange = { note = it },
            label = s.description,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactPrimaryButton(
                text = s.close,
                subtle = true,
                modifier = Modifier.weight(1f),
                onClick = onDismiss,
            )
            CompactPrimaryButton(
                text = s.save,
                modifier = Modifier.weight(1f),
                onClick = {
                    val amountCents = parseLocalizedAmountToCents(amountText)
                    val day = dayText.trim().toIntOrNull()?.coerceIn(1, 28) ?: 10
                    val dueDate = LocalDate(currentMonth.year, currentMonth.month, day)
                    when {
                        name.trim().isEmpty() -> error = s.description
                        amountCents == null || amountCents <= 0L -> error = s.amount
                        selectedCategoryId.isBlank() -> error = s.category
                        else ->
                            onSave(
                                name.trim(),
                                amountCents,
                                dueDate,
                                selectedCategoryId,
                                note.trim().takeIf { it.isNotEmpty() },
                                selectedCreditCardId,
                            )
                    }
                },
            )
        }
    }
}

@Composable
internal fun CardBillPartialDialog(
    s: AppStrings,
    bill: OpenCardBillSummary,
    onDismiss: () -> Unit,
    onSave: (Long?) -> Unit,
) {
    val initialCents = bill.manualPartialTotalCents ?: bill.displayAmountCents.takeIf { it > 0L }
    var amountText by remember(bill.cardId, initialCents) {
        mutableStateOf(
            initialCents?.let { cents ->
                val reais = cents / 100L
                val frac = (cents % 100L).toString().padStart(2, '0')
                "$reais,$frac"
            }.orEmpty(),
        )
    }
    var error by remember { mutableStateOf<String?>(null) }

    AppDialog(
        title = "${s.v38.cardPartialDialogTitle} • ${bill.displayName}",
        onClose = onDismiss,
        closeLabel = s.close,
        onDismissRequest = onDismiss,
    ) {
        Text(
            text = s.v38.cardPartialDialogHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (bill.accountedBeforePartialCents > 0L) {
            Text(
                text = s.v38.cardPartialAlreadyAccounted.replace("{amount}", formatBrl(bill.accountedBeforePartialCents)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val used = bill.liveBalanceCents
        val limit = bill.creditLimitCents
        if (used != null && limit != null) {
            Text(
                text =
                    s.v38.cardPartialLimitReference
                        .replace("{used}", formatBrl(used))
                        .replace("{limit}", formatBrl(limit)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        CompactInput(
            value = amountText,
            onValueChange = {
                amountText = it
                error = null
            },
            label = s.amount,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (bill.hasManualPartial) {
            CompactPrimaryButton(
                text = s.v38.cardPartialClearAction,
                subtle = true,
                danger = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onSave(null) },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactPrimaryButton(
                text = s.close,
                subtle = true,
                modifier = Modifier.weight(1f),
                onClick = onDismiss,
            )
            CompactPrimaryButton(
                text = s.save,
                modifier = Modifier.weight(1f),
                onClick = {
                    val amountCents = parseLocalizedAmountToCents(amountText)
                    when {
                        amountCents == null || amountCents <= 0L -> error = s.amount
                        amountCents <= bill.accountedBeforePartialCents ->
                            error =
                                s.v38.cardPartialMustExceedAccounted.replace(
                                    "{amount}",
                                    formatBrl(bill.accountedBeforePartialCents),
                                )
                        else -> onSave(amountCents)
                    }
                },
            )
        }
    }
}

internal fun parseLocalizedAmountToCents(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.startsWith('-')) return null
    val cleaned = trimmed.replace(Regex("[^0-9,.]"), "")
    if (cleaned.none(Char::isDigit)) return null

    val lastComma = cleaned.lastIndexOf(',')
    val lastDot = cleaned.lastIndexOf('.')
    val decimalIndex =
        when {
            lastComma >= 0 && lastDot >= 0 -> maxOf(lastComma, lastDot)
            lastComma >= 0 && cleaned.length - lastComma - 1 in 1..2 -> lastComma
            lastDot >= 0 && cleaned.length - lastDot - 1 in 1..2 -> lastDot
            else -> -1
        }
    val integralPart = if (decimalIndex >= 0) cleaned.substring(0, decimalIndex) else cleaned
    val separators = integralPart.filter { it == ',' || it == '.' }
    if (separators.isNotEmpty()) {
        if (separators.toSet().size != 1) return null
        val groups = integralPart.split(separators.first())
        if (groups.first().length !in 1..3 || groups.drop(1).any { it.length != 3 }) return null
    }
    val wholeDigits = integralPart.filter(Char::isDigit)
    val fractionalDigits =
        if (decimalIndex >= 0) {
            cleaned.substring(decimalIndex + 1).filter(Char::isDigit).padEnd(2, '0').take(2)
        } else {
            "00"
        }
    val whole = wholeDigits.ifEmpty { "0" }.toLongOrNull() ?: return null
    val fraction = fractionalDigits.toLongOrNull() ?: return null
    if (whole > (Long.MAX_VALUE - fraction) / 100L) return null
    return whole * 100L + fraction
}

internal fun formatCompactLimitBrl(cents: Long): String {
    val safe = cents.coerceAtLeast(0L)
    if (safe >= 1_000_000L) {
        val tenthsOfK = (safe + 5_000L) / 10_000L
        val wholeK = tenthsOfK / 10L
        val dec = tenthsOfK % 10L
        return if (dec == 0L) "R$ ${wholeK}k" else "R$ $wholeK,${dec}k"
    }
    val roundedReais = (safe + 50L) / 100L
    val raw = roundedReais.toString()
    val grouped =
        buildString {
            raw.forEachIndexed { index, ch ->
                val remaining = raw.length - index
                if (index > 0 && remaining % 3 == 0) append('.')
                append(ch)
            }
        }
    return "R$ $grouped"
}
