package com.samluiz.gyst.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.openfinance.LedgerMode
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
    onAddIncomeEntry: (String, Long, LocalDate, IncomeKind) -> Unit,
    onUpdateIncomeEntry: (String, String, Long, LocalDate, IncomeKind) -> Unit,
    onDeleteIncomeEntry: (String) -> Unit,
    onAddCreditCard: (String, Int, Int, ((String) -> Unit)?) -> Unit,
    onAddCategory: (String, ((String) -> Unit)?) -> Unit,
    onUpdateCategory: (String, String, ((Boolean) -> Unit)?) -> Unit,
    onDeleteCategory: (String, ((Boolean, Long) -> Unit)?) -> Unit,
    onAddSubscription: (String, Long, Int, String) -> Unit,
    onAddInstallment: (String, Long, Int, String) -> Unit,
    onUpdateExpense: (String, Long, String, String?, Boolean, LocalDate?, PaymentMethod?, String?) -> Unit,
    onDeleteExpense: (String) -> Unit,
    onUpdateSubscription: (String, String, Long, Int, String) -> Unit,
    onDeleteSubscription: (String) -> Unit,
    onUpdateInstallment: (String, String, Long, Int, String) -> Unit,
    onDeleteInstallment: (String) -> Unit,
    onDuplicateExpense: (String) -> Unit,
    onDuplicateSubscription: (String) -> Unit,
    onDuplicateInstallment: (String) -> Unit,
    canImportFromImages: Boolean = true,
    canImportStatements: Boolean = true,
    onOpenImageImport: () -> Unit,
    onOpenStatementImport: () -> Unit,
    onOpenOpenFinance: () -> Unit = {},
) {
    val dialogs = remember { ExpenseDialogState() }
    val categoryById = remember(state.categories) { state.categories.associateBy { it.id } }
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
    var rowMenuId by remember { mutableStateOf<String?>(null) }
    var addExpenseMenuExpanded by remember { mutableStateOf(false) }
    var selectedCategoryFilter by remember { mutableStateOf<String?>(null) }
    var subscriptionsVisibleCount by remember { mutableStateOf(30) }
    var installmentsVisibleCount by remember { mutableStateOf(30) }
    val expensesListState = rememberLazyListState()
    val incomesListState = rememberLazyListState()
    val subscriptionsListState = rememberLazyListState()
    val installmentsListState = rememberLazyListState()

    val filteredExpenses =
        remember(state.expenses, selectedCategoryFilter) {
            if (selectedCategoryFilter == null) {
                state.expenses
            } else {
                state.expenses.filter { it.categoryId == selectedCategoryFilter }
            }
        }

    val expensesTotal =
        if (selectedCategoryFilter != null) {
            filteredExpenses.sumOf { it.amountCents }
        } else {
            state.summary?.spentTotalCents ?: state.expenses.sumOf { it.amountCents }
        }
    val incomesTotal = state.incomes.sumOf { it.amountCents }
    val subscriptionsTotal = visibleSubscriptions.sumOf { it.amountCents }
    val installmentsTotal = visibleInstallments.sumOf { it.monthlyAmountCents }
    val activeSectionTotal =
        when (section) {
            ExpensesSection.DESPESAS -> expensesTotal
            ExpensesSection.RECEITAS -> incomesTotal
            ExpensesSection.ASSINATURAS -> subscriptionsTotal
            ExpensesSection.PARCELAMENTOS -> installmentsTotal
        }

    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage != selectedSectionIndex) {
            onSelectedSectionChange(pagerState.currentPage)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PanelCard(
            title = "",
            icon = null,
            truncateTitle = false,
            autoShrinkTitle = true,
            modifier = Modifier.weight(1f),
            headerCenter = {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    sections.forEachIndexed { index, current ->
                        val label =
                            when (current) {
                                ExpensesSection.DESPESAS -> s.expenses
                                ExpensesSection.RECEITAS -> s.ledger.inflows
                                ExpensesSection.ASSINATURAS -> s.subscriptions
                                ExpensesSection.PARCELAMENTOS -> s.installments
                            }
                        AppToggleChip(
                            selected = index == pagerState.currentPage,
                            onClick = { pagerScope.launch { pagerState.animateScrollToPage(index) } },
                            text = label,
                        )
                    }
                }
            },
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) { page ->
                when (sections[page]) {
                    ExpensesSection.DESPESAS ->
                        ExpensesSectionList(
                            s = s,
                            allExpenses = state.expenses,
                            filteredExpenses = filteredExpenses,
                            categoryById = categoryById,
                            cardById = cardById,
                            selectedCategoryFilter = selectedCategoryFilter,
                            onSelectCategoryFilter = { selectedCategoryFilter = it },
                            hasMoreExpenses = state.hasMoreExpenses,
                            isLoadingMoreExpenses = state.isLoadingMoreExpenses,
                            onLoadMoreExpenses = onLoadMoreExpenses,
                            listState = expensesListState,
                            rowMenuId = rowMenuId,
                            onRowMenuChange = { rowMenuId = it },
                            onEdit = { dialogs.editingExpenseId = it },
                            onDuplicate = onDuplicateExpense,
                            onDelete = onDeleteExpense,
                        )
                    ExpensesSection.RECEITAS ->
                        IncomesSectionList(
                            s = s,
                            incomes = state.incomes,
                            listState = incomesListState,
                            rowMenuId = rowMenuId,
                            onRowMenuChange = { rowMenuId = it },
                            onEdit = { dialogs.editingIncomeId = it },
                            onDelete = onDeleteIncomeEntry,
                        )
                    ExpensesSection.ASSINATURAS ->
                        SubscriptionsSectionList(
                            s = s,
                            visibleSubscriptions = visibleSubscriptions,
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
                            visibleCount = installmentsVisibleCount,
                            onLoadMore = { installmentsVisibleCount += 30 },
                            listState = installmentsListState,
                            rowMenuId = rowMenuId,
                            onRowMenuChange = { rowMenuId = it },
                            onEdit = { dialogs.editingInstallmentId = it },
                            onDuplicate = onDuplicateInstallment,
                            onDelete = onDeleteInstallment,
                        )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${s.total}: ${formatBrl(activeSectionTotal)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val isOpenFinanceMode = state.ledgerMode == LedgerMode.OPEN_FINANCE
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isOpenFinanceMode && (section == ExpensesSection.DESPESAS || section == ExpensesSection.RECEITAS)) {
                        IconCompactButton(
                            icon = Icons.Default.Sync,
                            contentDescription = s.openFinance.syncNow,
                            compact = true,
                            subtle = true,
                            enabled = !state.openFinance.isSyncing && !state.openFinance.isConnecting,
                            onClick = onOpenOpenFinance,
                        )
                    }
                    Box {
                        IconCompactButton(
                            icon = Icons.Default.Add,
                            contentDescription = s.add,
                            compact = true,
                            subtle = true,
                            onClick = {
                                when (section) {
                                    ExpensesSection.DESPESAS ->
                                        if (!isOpenFinanceMode && (canImportFromImages || canImportStatements)) {
                                            addExpenseMenuExpanded = true
                                        } else {
                                            dialogs.showAddExpenseDialog = true
                                        }
                                    ExpensesSection.RECEITAS -> dialogs.showAddIncomeDialog = true
                                    ExpensesSection.ASSINATURAS -> dialogs.showAddSubscriptionDialog = true
                                    ExpensesSection.PARCELAMENTOS -> dialogs.showAddInstallmentDialog = true
                                }
                            },
                        )
                        DropdownMenu(
                            expanded = addExpenseMenuExpanded && section == ExpensesSection.DESPESAS && !isOpenFinanceMode,
                            onDismissRequest = { addExpenseMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(s.imageImportManualEntry) },
                                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                                onClick = {
                                    addExpenseMenuExpanded = false
                                    dialogs.showAddExpenseDialog = true
                                },
                            )
                            if (state.openFinance.config.isConfigured) {
                                DropdownMenuItem(
                                    text = { Text(s.openFinance.menuEntry) },
                                    leadingIcon = { Icon(Icons.Default.AccountBalance, contentDescription = null) },
                                    onClick = {
                                        addExpenseMenuExpanded = false
                                        onOpenOpenFinance()
                                    },
                                )
                            }
                            if (canImportStatements) {
                                DropdownMenuItem(
                                    text = { Text(s.statementImport.menuEntry) },
                                    leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                                    onClick = {
                                        addExpenseMenuExpanded = false
                                        onOpenStatementImport()
                                    },
                                )
                            }
                            if (canImportFromImages) {
                                DropdownMenuItem(
                                    text = { Text(s.imageImportEntry) },
                                    leadingIcon = { Icon(Icons.Default.AddPhotoAlternate, contentDescription = null) },
                                    onClick = {
                                        addExpenseMenuExpanded = false
                                        onOpenImageImport()
                                    },
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
            }
        }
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
private fun ExpensesSectionList(
    s: AppStrings,
    allExpenses: List<Expense>,
    filteredExpenses: List<Expense>,
    categoryById: Map<String, Category>,
    cardById: Map<String, CreditCard>,
    selectedCategoryFilter: String?,
    onSelectCategoryFilter: (String?) -> Unit,
    hasMoreExpenses: Boolean,
    isLoadingMoreExpenses: Boolean,
    onLoadMoreExpenses: () -> Unit,
    listState: LazyListState,
    rowMenuId: String?,
    onRowMenuChange: (String?) -> Unit,
    onEdit: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val activeCategoryIds = remember(allExpenses) { allExpenses.map { it.categoryId }.distinct() }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (activeCategoryIds.size > 1 || selectedCategoryFilter != null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppToggleChip(
                    selected = selectedCategoryFilter == null,
                    onClick = { onSelectCategoryFilter(null) },
                    text = s.ledger.allCategories,
                )
                activeCategoryIds.forEach { categoryId ->
                    val name = categoryById[categoryId]?.name ?: return@forEach
                    AppToggleChip(
                        selected = selectedCategoryFilter == categoryId,
                        onClick = {
                            onSelectCategoryFilter(if (selectedCategoryFilter == categoryId) null else categoryId)
                        },
                        text = name,
                    )
                }
            }
        }

        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f), state = listState) {
            if (filteredExpenses.isEmpty()) {
                item { EmptyListPlaceholder(s.noRecords) }
            } else {
                itemsIndexed(filteredExpenses, key = { _, item -> item.id }) { index, item ->
                    val methodLabel = paymentMethodLabel(item.paymentMethod, s)
                    val cardSuffix =
                        item.creditCardId
                            ?.takeIf { item.paymentMethod == PaymentMethod.CREDIT }
                            ?.let { cardById[it]?.name }
                            ?.let { " ($it)" }
                            .orEmpty()
                    val subtitle =
                        "${formatLocalDateHuman(item.occurredAt, s.languageCode)} • " +
                            "${categoryById[item.categoryId]?.name ?: s.category} • $methodLabel$cardSuffix"
                    LedgerRow(
                        title = item.displayDescription() ?: s.noDescription,
                        subtitle = subtitle,
                        amountText = formatBrl(item.amountCents),
                        s = s,
                        menuExpanded = rowMenuId == item.id,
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
                    if (index < filteredExpenses.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    }
                }
                if (hasMoreExpenses && selectedCategoryFilter == null) {
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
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
    incomes: List<IncomeEntry>,
    listState: LazyListState,
    rowMenuId: String?,
    onRowMenuChange: (String?) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
        if (incomes.isEmpty()) {
            item { EmptyListPlaceholder(s.noRecords) }
        } else {
            itemsIndexed(incomes, key = { _, item -> item.id }) { index, item ->
                val subtitle =
                    "${formatLocalDateHuman(item.receivedAt, s.languageCode)} • ${incomeKindLabel(item.kind, s)}"
                LedgerRow(
                    title = item.description,
                    subtitle = subtitle,
                    amountText = "+ ${formatBrl(item.amountCents)}",
                    s = s,
                    menuExpanded = rowMenuId == item.id,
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
                if (index < incomes.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                }
            }
        }
    }
}

@Composable
private fun SubscriptionsSectionList(
    s: AppStrings,
    visibleSubscriptions: List<Subscription>,
    visibleCount: Int,
    onLoadMore: () -> Unit,
    listState: LazyListState,
    rowMenuId: String?,
    onRowMenuChange: (String?) -> Unit,
    onEdit: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val items = visibleSubscriptions.take(visibleCount)
    LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
        if (items.isEmpty()) {
            item { EmptyListPlaceholder(s.noRecords) }
        } else {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                LedgerRow(
                    title = item.name,
                    subtitle = "${s.ledger.billingDay} ${item.billingDay}",
                    amountText = formatBrl(item.amountCents),
                    s = s,
                    menuExpanded = rowMenuId == item.id,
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
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                }
            }
            if (visibleSubscriptions.size > visibleCount) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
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
    visibleCount: Int,
    onLoadMore: () -> Unit,
    listState: LazyListState,
    rowMenuId: String?,
    onRowMenuChange: (String?) -> Unit,
    onEdit: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val items = visibleInstallments.take(visibleCount)
    LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
        if (items.isEmpty()) {
            item { EmptyListPlaceholder(s.noRecords) }
        } else {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                val range =
                    "${formatYearMonthHuman(item.startYearMonth, s.languageCode)} -> " +
                        formatYearMonthHuman(item.endYearMonth, s.languageCode)
                LedgerRow(
                    title = item.name,
                    subtitle = range,
                    amountText = formatBrl(item.monthlyAmountCents),
                    s = s,
                    menuExpanded = rowMenuId == item.id,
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
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                }
            }
            if (visibleInstallments.size > visibleCount) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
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
private fun LedgerRow(
    title: String,
    subtitle: String,
    amountText: String,
    s: AppStrings,
    menuExpanded: Boolean,
    onToggleMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            amountText,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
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
                DropdownMenuItem(text = { Text(s.delete) }, onClick = onDelete)
            }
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
