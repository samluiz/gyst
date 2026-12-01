package com.samluiz.gyst.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.service.StatementImportReviewItem
import com.samluiz.gyst.domain.service.StatementImportService
import com.samluiz.gyst.domain.service.StatementImportState
import kotlinx.coroutines.launch

@Composable
internal fun StatementImportRoute(
    s: AppStrings,
    service: StatementImportService,
    categories: List<Category>,
    creditCards: List<CreditCard>,
    onBack: () -> Unit,
    onImportCompleted: () -> Unit,
) {
    val state by service.state.collectAsState()
    val scope = rememberCoroutineScope()

    StatementImportScreen(
        s = s,
        state = state,
        categories = categories,
        creditCards = creditCards,
        onBack = {
            service.reset()
            onBack()
        },
        onPickFile = { scope.launch { service.pickAndParseFile() } },
        onToggleItem = service::toggleItem,
        onSetAllSelected = service::setAllSelected,
        onSelectCategory = service::updateItemCategory,
        onSelectPaymentMethod = { rowId, method -> service.updateItemPaymentMethod(rowId, method) },
        onApplyCreditCard = service::applyCreditCardToCreditRows,
        onImportSelected = {
            scope.launch {
                val imported = service.importSelected()
                if (imported) onImportCompleted()
            }
        },
    )
}

@Composable
private fun StatementImportScreen(
    s: AppStrings,
    state: StatementImportState,
    categories: List<Category>,
    creditCards: List<CreditCard>,
    onBack: () -> Unit,
    onPickFile: () -> Unit,
    onToggleItem: (String) -> Unit,
    onSetAllSelected: (Boolean) -> Unit,
    onSelectCategory: (String, String) -> Unit,
    onSelectPaymentMethod: (String, PaymentMethod) -> Unit,
    onApplyCreditCard: (String?) -> Unit,
    onImportSelected: () -> Unit,
) {
    val strings = s.statementImport
    val categoryById = remember(categories) { categories.associateBy { it.id } }
    var selectedBulkCardId by remember(state.fileName) { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconCompactButton(
                onClick = onBack,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = s.close,
                compact = true,
            )
            Text(
                strings.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
        }

        state.errorMessage?.let { rawError ->
            val message =
                when (rawError) {
                    "empty" -> strings.emptyResult
                    else -> strings.importError
                }
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        when {
            state.completed ->
                StatementCompletedCard(
                    s = s,
                    expensesCount = state.importedExpensesCount,
                    incomesCount = state.importedIncomesCount,
                    onDone = onBack,
                )
            state.items.isEmpty() ->
                PanelCard(title = strings.title, icon = Icons.Default.Description) {
                    Text(
                        strings.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CompactPrimaryButton(
                        text = strings.pickFile,
                        loading = state.isBusy,
                        enabled = state.isAvailable && !state.isBusy,
                        compact = false,
                        squared = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onPickFile,
                    )
                }
            else -> {
                StatementReviewHeader(
                    s = s,
                    state = state,
                    creditCards = creditCards,
                    selectedBulkCardId = selectedBulkCardId,
                    onPickFile = onPickFile,
                    onSetAllSelected = onSetAllSelected,
                    onApplyCreditCard = { cardId ->
                        selectedBulkCardId = cardId
                        onApplyCreditCard(cardId)
                    },
                )
                PanelCard(
                    title = state.fileName ?: strings.title,
                    icon = Icons.Default.Description,
                    modifier = Modifier.weight(1f),
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(state.items, key = { _, item -> item.row.rowId }) { index, item ->
                            StatementReviewRow(
                                s = s,
                                item = item,
                                categories = categories,
                                categoryName = item.categoryId?.let { categoryById[it]?.name } ?: s.category,
                                onToggle = { onToggleItem(item.row.rowId) },
                                onSelectCategory = { catId -> onSelectCategory(item.row.rowId, catId) },
                                onSelectPaymentMethod = { method -> onSelectPaymentMethod(item.row.rowId, method) },
                            )
                            if (index < state.items.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                            }
                        }
                    }
                    CompactPrimaryButton(
                        text = "${strings.importSelected} (${state.selectedCount})",
                        loading = state.isBusy,
                        enabled = state.selectedCount > 0 && !state.isBusy,
                        compact = false,
                        squared = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onImportSelected,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatementCompletedCard(
    s: AppStrings,
    expensesCount: Int,
    incomesCount: Int,
    onDone: () -> Unit,
) {
    val body =
        s.statementImport.completedBody
            .replace("{expenses}", expensesCount.toString())
            .replace("{incomes}", incomesCount.toString())
    PanelCard(title = s.statementImport.completedTitle, icon = Icons.Default.CheckCircle) {
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CompactPrimaryButton(
            text = s.statementImport.backToExpenses,
            compact = false,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onDone,
        )
    }
}

@Composable
private fun StatementReviewHeader(
    s: AppStrings,
    state: StatementImportState,
    creditCards: List<CreditCard>,
    selectedBulkCardId: String?,
    onPickFile: () -> Unit,
    onSetAllSelected: (Boolean) -> Unit,
    onApplyCreditCard: (String?) -> Unit,
) {
    val strings = s.statementImport
    val summary =
        strings.selectedSummary
            .replace("{selected}", state.selectedCount.toString())
            .replace("{total}", state.items.size.toString())
    val allSelected = state.selectedCount == state.items.size
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                summary,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppToggleChip(
                    selected = allSelected,
                    onClick = { onSetAllSelected(!allSelected) },
                    text = if (allSelected) strings.clearSelection else strings.selectAll,
                )
                AppToggleChip(
                    selected = false,
                    onClick = onPickFile,
                    text = strings.chooseAnotherFile,
                )
            }
        }
        if (state.hasCreditRows && creditCards.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    strings.applyCardToAll,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppToggleChip(
                        selected = selectedBulkCardId == null,
                        onClick = { onApplyCreditCard(null) },
                        text = s.ledger.noCreditCard,
                    )
                    creditCards.forEach { card ->
                        AppToggleChip(
                            selected = selectedBulkCardId == card.id,
                            onClick = { onApplyCreditCard(card.id) },
                            text = card.name,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatementReviewRow(
    s: AppStrings,
    item: StatementImportReviewItem,
    categories: List<Category>,
    categoryName: String,
    onToggle: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onSelectPaymentMethod: (PaymentMethod) -> Unit,
) {
    var categoryMenuOpen by remember { mutableStateOf(false) }
    var paymentMenuOpen by remember { mutableStateOf(false) }
    val amountText =
        if (item.kind == StatementRowKind.EXPENSE) {
            formatBrl(item.row.amountCents)
        } else {
            "+ ${formatBrl(item.row.amountCents)}"
        }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Checkbox(checked = item.selected, onCheckedChange = { onToggle() })
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    item.row.description,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val dateLabel = formatLocalDateHuman(item.row.date, s.languageCode)
                val kindHint =
                    when (item.kind) {
                        StatementRowKind.EXPENSE -> paymentMethodLabel(item.paymentMethod, s)
                        StatementRowKind.INCOME -> s.ledger.inflowKindIncome
                        StatementRowKind.REFUND -> s.ledger.inflowKindRefund
                    }
                val dupSuffix = if (item.isPossibleDuplicate) " • ${s.statementImport.possibleDuplicate}" else ""
                Text(
                    "$dateLabel • $kindHint$dupSuffix",
                    style = MaterialTheme.typography.labelSmall,
                    color =
                        if (item.isPossibleDuplicate) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                amountText,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (item.kind == StatementRowKind.EXPENSE && item.selected) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box {
                    AppToggleChip(
                        selected = item.categoryId != null,
                        onClick = { categoryMenuOpen = true },
                        text = categoryName,
                    )
                    DropdownMenu(expanded = categoryMenuOpen, onDismissRequest = { categoryMenuOpen = false }) {
                        categories.forEach { category ->
                            DropdownMenuItem(
                                text = { Text(category.name) },
                                onClick = {
                                    categoryMenuOpen = false
                                    onSelectCategory(category.id)
                                },
                            )
                        }
                    }
                }
                Box {
                    AppToggleChip(
                        selected = false,
                        onClick = { paymentMenuOpen = true },
                        text = paymentMethodLabel(item.paymentMethod, s),
                    )
                    DropdownMenu(expanded = paymentMenuOpen, onDismissRequest = { paymentMenuOpen = false }) {
                        PaymentMethod.entries.forEach { method ->
                            DropdownMenuItem(
                                text = { Text(paymentMethodLabel(method, s)) },
                                onClick = {
                                    paymentMenuOpen = false
                                    onSelectPaymentMethod(method)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
