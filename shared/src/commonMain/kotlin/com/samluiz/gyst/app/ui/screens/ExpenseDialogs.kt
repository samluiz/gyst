package com.samluiz.gyst.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.SubscriptionBillingMode
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.presentation.MainState
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

internal class ExpenseDialogState {
    var showAddExpenseDialog by mutableStateOf(false)
    var showAddIncomeDialog by mutableStateOf(false)
    var showAddSubscriptionDialog by mutableStateOf(false)
    var showAddInstallmentDialog by mutableStateOf(false)
    var showAddCreditCardDialog by mutableStateOf(false)
    var pendingCreditCardCallback by mutableStateOf<((String) -> Unit)?>(null)
    var editingExpenseId by mutableStateOf<String?>(null)
    var editingIncomeId by mutableStateOf<String?>(null)
    var editingSubscriptionId by mutableStateOf<String?>(null)
    var editingInstallmentId by mutableStateOf<String?>(null)
}

internal fun paymentMethodLabel(
    method: PaymentMethod,
    s: AppStrings,
): String =
    when (method) {
        PaymentMethod.PIX -> s.imageImportPaymentPix
        PaymentMethod.DEBIT -> s.imageImportPaymentDebit
        PaymentMethod.CREDIT -> s.ledger.paymentCredit
        PaymentMethod.CASH -> s.imageImportPaymentCash
        PaymentMethod.TRANSFER -> s.imageImportPaymentTransfer
    }

internal fun incomeKindLabel(
    kind: IncomeKind,
    s: AppStrings,
): String =
    when (kind) {
        IncomeKind.INCOME -> s.ledger.inflowKindIncome
        IncomeKind.REFUND -> s.ledger.inflowKindRefund
        IncomeKind.OTHER -> s.ledger.inflowKindOther
    }

private fun defaultDateForCycle(
    cycleMonth: YearMonth,
    cycleConfig: FinancialCycleConfig,
): LocalDate {
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    return FinancialCycle.suggestedEntryDate(cycleMonth, today, cycleConfig)
}

private fun parseIsoLocalDate(raw: String): LocalDate? = runCatching { LocalDate.parse(raw.trim()) }.getOrNull()

@Composable
internal fun ExpenseDialogs(
    s: AppStrings,
    state: MainState,
    dialogs: ExpenseDialogState,
    onAddExpense: (Long, String, String?, Boolean, LocalDate?, PaymentMethod, String?) -> Unit,
    onAddIncomeEntry: (String, Long, LocalDate, IncomeKind, YearMonth?) -> Unit,
    onUpdateIncomeEntry: (String, String, Long, LocalDate, IncomeKind, YearMonth?) -> Unit,
    onAddCreditCard: (String, Int, Int, ((String) -> Unit)?) -> Unit,
    onAddCategory: (String, ((String) -> Unit)?) -> Unit,
    onUpdateCategory: (String, String, ((Boolean) -> Unit)?) -> Unit,
    onDeleteCategory: (String, ((Boolean, Long) -> Unit)?) -> Unit,
    onAddSubscription: (String, Long, Int, String, YearMonth?, String?, SubscriptionBillingMode, String?) -> Unit,
    onAddInstallment: (String, Long, Int, String, String?) -> Unit,
    onUpdateExpense: (String, Long, String, String?, Boolean, LocalDate?, PaymentMethod?, String?) -> Unit,
    onUpdateSubscription: (String, String, Long, Int, String, YearMonth?, String?, SubscriptionBillingMode, String?) -> Unit,
    onUpdateInstallment: (String, String, Long, Int, String, String?) -> Unit,
) {
    if (dialogs.showAddExpenseDialog) {
        val defaultDate =
            remember(state.currentMonth, state.cycleConfig) {
                defaultDateForCycle(state.currentMonth, state.cycleConfig)
            }
        ExpenseFormDialog(
            s = s,
            state = state,
            title = s.newExpense,
            submitLabel = s.add,
            initialDescription = "",
            initialAmountCents = "",
            initialDate = defaultDate.toString(),
            initialPaymentMethod = PaymentMethod.DEBIT,
            initialCreditCardId = null,
            initialCategoryId = null,
            initialRecurring = false,
            onDismiss = { dialogs.showAddExpenseDialog = false },
            onRequestNewCreditCard = { callback ->
                dialogs.pendingCreditCardCallback = callback
                dialogs.showAddCreditCardDialog = true
            },
            onAddCategory = onAddCategory,
            onUpdateCategory = onUpdateCategory,
            onDeleteCategory = onDeleteCategory,
            onSubmit = { amountCents, categoryId, note, recurring, date, method, cardId ->
                onAddExpense(amountCents, categoryId, note, recurring, date, method, cardId)
                dialogs.showAddExpenseDialog = false
            },
        )
    }

    dialogs.editingExpenseId?.let { expenseId ->
        val current = state.expenses.firstOrNull { it.id == expenseId }
        if (current != null) {
            ExpenseFormDialog(
                s = s,
                state = state,
                title = s.ledger.editExpense,
                submitLabel = s.edit,
                initialDescription = current.displayDescription().orEmpty(),
                initialAmountCents = current.amountCents.toString(),
                initialDate = current.occurredAt.toString(),
                initialPaymentMethod = current.paymentMethod,
                initialCreditCardId = current.creditCardId,
                initialCategoryId = current.categoryId,
                initialRecurring = current.recurrenceType == RecurrenceType.MONTHLY,
                onDismiss = { dialogs.editingExpenseId = null },
                onRequestNewCreditCard = { callback ->
                    dialogs.pendingCreditCardCallback = callback
                    dialogs.showAddCreditCardDialog = true
                },
                onAddCategory = onAddCategory,
                onUpdateCategory = onUpdateCategory,
                onDeleteCategory = onDeleteCategory,
                onSubmit = { amountCents, categoryId, note, recurring, date, method, cardId ->
                    onUpdateExpense(expenseId, amountCents, categoryId, note, recurring, date, method, cardId)
                    dialogs.editingExpenseId = null
                },
            )
        }
    }

    if (dialogs.showAddIncomeDialog) {
        val defaultDate =
            remember(state.currentMonth, state.cycleConfig) {
                defaultDateForCycle(state.currentMonth, state.cycleConfig)
            }
        IncomeFormDialog(
            s = s,
            title = s.ledger.newInflow,
            submitLabel = s.add,
            initialDescription = "",
            initialAmountCents = "",
            initialDate = defaultDate.toString(),
            initialKind = IncomeKind.INCOME,
            initialCycleYearMonth = null,
            cycleConfig = state.cycleConfig,
            onDismiss = { dialogs.showAddIncomeDialog = false },
            onSubmit = { description, amountCents, date, kind, cycleYm ->
                onAddIncomeEntry(description, amountCents, date, kind, cycleYm)
                dialogs.showAddIncomeDialog = false
            },
        )
    }

    dialogs.editingIncomeId?.let { incomeId ->
        val current = state.incomes.firstOrNull { it.id == incomeId }
        if (current != null) {
            IncomeFormDialog(
                s = s,
                title = s.ledger.editInflow,
                submitLabel = s.edit,
                initialDescription = current.description,
                initialAmountCents = current.amountCents.toString(),
                initialDate = current.receivedAt.toString(),
                initialKind = current.kind,
                initialCycleYearMonth = current.cycleYearMonth,
                cycleConfig = state.cycleConfig,
                onDismiss = { dialogs.editingIncomeId = null },
                onSubmit = { description, amountCents, date, kind, cycleYm ->
                    onUpdateIncomeEntry(incomeId, description, amountCents, date, kind, cycleYm)
                    dialogs.editingIncomeId = null
                },
            )
        }
    }

    if (dialogs.showAddSubscriptionDialog) {
        SubscriptionFormDialog(
            s = s,
            state = state,
            submitLabel = s.add,
            initialName = "",
            initialAmountCents = "",
            initialBillingDay = "10",
            initialCategoryId = null,
            initialEndYearMonth = null,
            initialMatchKeyword = null,
            initialBillingMode = SubscriptionBillingMode.AUTO,
            initialCreditCardId = null,
            onDismiss = { dialogs.showAddSubscriptionDialog = false },
            onAddCategory = onAddCategory,
            onUpdateCategory = onUpdateCategory,
            onDeleteCategory = onDeleteCategory,
            onSubmit = { name, amountCents, day, categoryId, endMonth, matchKeyword, billingMode, creditCardId ->
                onAddSubscription(name, amountCents, day, categoryId, endMonth, matchKeyword, billingMode, creditCardId)
                dialogs.showAddSubscriptionDialog = false
            },
        )
    }

    dialogs.editingSubscriptionId?.let { subscriptionId ->
        val current = state.subscriptions.firstOrNull { it.id == subscriptionId }
        if (current != null) {
            SubscriptionFormDialog(
                s = s,
                state = state,
                submitLabel = s.edit,
                initialName = current.name,
                initialAmountCents = current.amountCents.toString(),
                initialBillingDay = current.billingDay.toString(),
                initialCategoryId = current.categoryId,
                initialEndYearMonth = current.endYearMonth,
                initialMatchKeyword = current.matchKeyword,
                initialBillingMode = current.billingMode,
                initialCreditCardId = current.creditCardId,
                onDismiss = { dialogs.editingSubscriptionId = null },
                onAddCategory = onAddCategory,
                onUpdateCategory = onUpdateCategory,
                onDeleteCategory = onDeleteCategory,
                onSubmit = { name, amountCents, day, categoryId, endMonth, matchKeyword, billingMode, creditCardId ->
                    onUpdateSubscription(
                        subscriptionId,
                        name,
                        amountCents,
                        day,
                        categoryId,
                        endMonth,
                        matchKeyword,
                        billingMode,
                        creditCardId,
                    )
                    dialogs.editingSubscriptionId = null
                },
            )
        }
    }

    if (dialogs.showAddInstallmentDialog) {
        InstallmentFormDialog(
            s = s,
            state = state,
            submitLabel = s.add,
            initialName = "",
            initialTotalAmountCents = "",
            initialTotalInstallments = "12",
            initialCategoryId = null,
            initialCreditCardId = null,
            onDismiss = { dialogs.showAddInstallmentDialog = false },
            onAddCategory = onAddCategory,
            onUpdateCategory = onUpdateCategory,
            onDeleteCategory = onDeleteCategory,
            onSubmit = { name, totalAmountCents, totalInstallments, categoryId, creditCardId ->
                onAddInstallment(name, totalAmountCents, totalInstallments, categoryId, creditCardId)
                dialogs.showAddInstallmentDialog = false
            },
        )
    }

    dialogs.editingInstallmentId?.let { installmentId ->
        val current = state.installments.firstOrNull { it.id == installmentId }
        if (current != null) {
            InstallmentFormDialog(
                s = s,
                state = state,
                submitLabel = s.edit,
                initialName = current.name,
                initialTotalAmountCents = current.totalAmountCents.toString(),
                initialTotalInstallments = current.totalInstallments.toString(),
                initialCategoryId = current.categoryId,
                initialCreditCardId = current.creditCardId,
                onDismiss = { dialogs.editingInstallmentId = null },
                onAddCategory = onAddCategory,
                onUpdateCategory = onUpdateCategory,
                onDeleteCategory = onDeleteCategory,
                onSubmit = { name, totalAmountCents, totalInstallments, categoryId, creditCardId ->
                    onUpdateInstallment(installmentId, name, totalAmountCents, totalInstallments, categoryId, creditCardId)
                    dialogs.editingInstallmentId = null
                },
            )
        }
    }

    if (dialogs.showAddCreditCardDialog) {
        AddCreditCardDialog(
            s = s,
            onDismiss = {
                dialogs.showAddCreditCardDialog = false
                dialogs.pendingCreditCardCallback = null
            },
            onSave = { name, closingDay, dueDay ->
                val callback = dialogs.pendingCreditCardCallback
                dialogs.showAddCreditCardDialog = false
                dialogs.pendingCreditCardCallback = null
                onAddCreditCard(name, closingDay, dueDay, callback)
            },
        )
    }
}

@Composable
private fun ExpenseFormDialog(
    s: AppStrings,
    state: MainState,
    title: String,
    submitLabel: String,
    initialDescription: String,
    initialAmountCents: String,
    initialDate: String,
    initialPaymentMethod: PaymentMethod,
    initialCreditCardId: String?,
    initialCategoryId: String?,
    initialRecurring: Boolean,
    onDismiss: () -> Unit,
    onRequestNewCreditCard: ((String) -> Unit) -> Unit,
    onAddCategory: (String, ((String) -> Unit)?) -> Unit,
    onUpdateCategory: (String, String, ((Boolean) -> Unit)?) -> Unit,
    onDeleteCategory: (String, ((Boolean, Long) -> Unit)?) -> Unit,
    onSubmit: (Long, String, String?, Boolean, LocalDate?, PaymentMethod, String?) -> Unit,
) {
    var description by remember(initialDescription, initialDate) { mutableStateOf(initialDescription) }
    var amountCentsDigits by remember(initialAmountCents, initialDate) { mutableStateOf(initialAmountCents) }
    var dateText by remember(initialDate) { mutableStateOf(initialDate) }
    var paymentMethod by remember(initialPaymentMethod, initialDate) { mutableStateOf(initialPaymentMethod) }
    var selectedCardId by remember(initialCreditCardId, initialDate) { mutableStateOf(initialCreditCardId) }
    var recurring by remember(initialRecurring, initialDate) { mutableStateOf(initialRecurring) }
    var selectedCategoryId by remember(initialCategoryId, initialDate) { mutableStateOf(initialCategoryId) }
    var attemptedSave by remember { mutableStateOf(false) }

    val selectedCategory = state.categories.firstOrNull { it.id == selectedCategoryId }
    val amountCents = amountCentsDigits.toLongOrNull() ?: 0L
    val parsedDate = parseIsoLocalDate(dateText)
    val amountInvalid = amountCents <= 0L
    val dateInvalid = parsedDate == null
    val categoryInvalid = selectedCategory == null
    val canSave = !amountInvalid && !dateInvalid && !categoryInvalid

    AppDialog(
        title = title,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 440.dp,
        onDismissRequest = onDismiss,
    ) {
        CompactInput(description, { description = it }, s.description)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactMoneyInput(
                amountCentsDigits,
                { amountCentsDigits = it.filter(Char::isDigit) },
                s.amount,
                modifier = Modifier.weight(1f),
                isError = attemptedSave && amountInvalid,
            )
            CompactInput(
                value = dateText,
                onValueChange = { dateText = it },
                label = s.ledger.date,
                modifier = Modifier.width(126.dp),
                isError = attemptedSave && dateInvalid,
                keyboardType = KeyboardType.Ascii,
            )
        }
        PaymentMethodSelector(
            s = s,
            selectedMethod = paymentMethod,
            onSelectMethod = { method ->
                paymentMethod = method
                if (method != PaymentMethod.CREDIT) {
                    selectedCardId = null
                }
            },
            creditCards = state.creditCards,
            selectedCardId = selectedCardId,
            onSelectCard = { selectedCardId = it },
            onAddCard = { onRequestNewCreditCard { createdId -> selectedCardId = createdId } },
        )
        CategoryPicker(
            s = s,
            categories = state.categories,
            selectedCategoryId = selectedCategoryId,
            onSelectCategory = { selectedCategoryId = it },
            onAddCategory = onAddCategory,
            onUpdateCategory = onUpdateCategory,
            onDeleteCategory = onDeleteCategory,
            isError = attemptedSave && categoryInvalid,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(s.monthly, style = MaterialTheme.typography.labelMedium)
            Switch(
                checked = recurring,
                onCheckedChange = { recurring = it },
                modifier = Modifier.scale(0.82f),
                colors = appSwitchColors(),
            )
        }
        CompactPrimaryButton(
            submitLabel,
            enabled = canSave,
            compact = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                attemptedSave = true
                if (!canSave) return@CompactPrimaryButton
                val category = selectedCategory
                onSubmit(
                    amountCents,
                    category.id,
                    description.takeIf(String::isNotBlank),
                    recurring,
                    parsedDate,
                    paymentMethod,
                    selectedCardId.takeIf { paymentMethod == PaymentMethod.CREDIT },
                )
            },
        )
    }
}

@Composable
private fun PaymentMethodSelector(
    s: AppStrings,
    selectedMethod: PaymentMethod,
    onSelectMethod: (PaymentMethod) -> Unit,
    creditCards: List<CreditCard>,
    selectedCardId: String?,
    onSelectCard: (String?) -> Unit,
    onAddCard: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            s.ledger.paymentMethod,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PaymentMethod.entries.forEach { method ->
                AppToggleChip(
                    selected = selectedMethod == method,
                    onClick = { onSelectMethod(method) },
                    text = paymentMethodLabel(method, s),
                )
            }
        }
        if (selectedMethod == PaymentMethod.CREDIT) {
            Text(
                s.ledger.creditCard,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppToggleChip(
                    selected = selectedCardId == null,
                    onClick = { onSelectCard(null) },
                    text = s.ledger.noCreditCard,
                )
                creditCards.forEach { card ->
                    AppToggleChip(
                        selected = selectedCardId == card.id,
                        onClick = { onSelectCard(card.id) },
                        text = card.name,
                    )
                }
                AppToggleChip(
                    selected = false,
                    onClick = onAddCard,
                    text = "+ ${s.ledger.newCreditCard}",
                )
            }
        }
    }
}

@Composable
private fun IncomeFormDialog(
    s: AppStrings,
    title: String,
    submitLabel: String,
    initialDescription: String,
    initialAmountCents: String,
    initialDate: String,
    initialKind: IncomeKind,
    initialCycleYearMonth: YearMonth?,
    cycleConfig: FinancialCycleConfig,
    onDismiss: () -> Unit,
    onSubmit: (String, Long, LocalDate, IncomeKind, YearMonth?) -> Unit,
) {
    var description by remember(initialDescription, initialDate) { mutableStateOf(initialDescription) }
    var amountCentsDigits by remember(initialAmountCents, initialDate) { mutableStateOf(initialAmountCents) }
    var dateText by remember(initialDate) { mutableStateOf(initialDate) }
    var kind by remember(initialKind, initialDate) { mutableStateOf(initialKind) }
    var selectedCycleYm by remember(initialCycleYearMonth, initialDate) { mutableStateOf(initialCycleYearMonth) }
    var attemptedSave by remember { mutableStateOf(false) }

    val amountCents = amountCentsDigits.toLongOrNull() ?: 0L
    val parsedDate = parseIsoLocalDate(dateText)
    val autoCycleMonth = parsedDate?.let { FinancialCycle.cycleMonthForDate(it, cycleConfig) }
    val descriptionInvalid = description.isBlank()
    val amountInvalid = amountCents <= 0L
    val dateInvalid = parsedDate == null
    val canSave = !descriptionInvalid && !amountInvalid && !dateInvalid

    AppDialog(
        title = title,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 420.dp,
        onDismissRequest = onDismiss,
    ) {
        CompactInput(
            description,
            { description = it },
            s.description,
            isError = attemptedSave && descriptionInvalid,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactMoneyInput(
                amountCentsDigits,
                { amountCentsDigits = it.filter(Char::isDigit) },
                s.amount,
                modifier = Modifier.weight(1f),
                isError = attemptedSave && amountInvalid,
            )
            CompactInput(
                value = dateText,
                onValueChange = { dateText = it },
                label = s.ledger.date,
                modifier = Modifier.width(126.dp),
                isError = attemptedSave && dateInvalid,
                keyboardType = KeyboardType.Ascii,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IncomeKind.entries.forEach { option ->
                AppToggleChip(
                    selected = kind == option,
                    onClick = { kind = option },
                    text = incomeKindLabel(option, s),
                )
            }
        }
        if (autoCycleMonth != null) {
            val prevCycle = autoCycleMonth.plusMonths(-1)
            val nextCycle = autoCycleMonth.plusMonths(1)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = s.ledger.inflowCycleLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val fmtYm = { ym: YearMonth -> "${ym.month.toString().padStart(2, '0')}/${ym.year}" }
                    AppToggleChip(
                        selected = selectedCycleYm == null,
                        onClick = { selectedCycleYm = null },
                        text = "${s.ledger.inflowCycleAuto} (${fmtYm(autoCycleMonth)})",
                    )
                    AppToggleChip(
                        selected = selectedCycleYm == nextCycle,
                        onClick = { selectedCycleYm = nextCycle },
                        text = fmtYm(nextCycle),
                    )
                    AppToggleChip(
                        selected = selectedCycleYm == prevCycle,
                        onClick = { selectedCycleYm = prevCycle },
                        text = fmtYm(prevCycle),
                    )
                }
                Text(
                    text = s.ledger.inflowCycleHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        CompactPrimaryButton(
            submitLabel,
            enabled = canSave,
            compact = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                attemptedSave = true
                if (!canSave) return@CompactPrimaryButton
                val effectiveOverride = selectedCycleYm?.takeIf { it != autoCycleMonth }
                onSubmit(description.trim(), amountCents, checkNotNull(parsedDate), kind, effectiveOverride)
            },
        )
    }
}

@Composable
private fun AddCreditCardDialog(
    s: AppStrings,
    onDismiss: () -> Unit,
    onSave: (String, Int, Int) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var closingDay by remember { mutableStateOf("25") }
    var dueDay by remember { mutableStateOf("5") }
    var attemptedSave by remember { mutableStateOf(false) }

    val closingInt = closingDay.toIntOrNull() ?: 0
    val dueInt = dueDay.toIntOrNull() ?: 0
    val nameInvalid = name.isBlank()
    val closingInvalid = closingInt !in 1..31
    val dueInvalid = dueInt !in 1..31
    val canSave = !nameInvalid && !closingInvalid && !dueInvalid

    AppDialog(
        title = s.ledger.newCreditCard,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 380.dp,
        onDismissRequest = onDismiss,
    ) {
        CompactInput(name, { name = it }, s.ledger.cardName, isError = attemptedSave && nameInvalid)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactInput(
                closingDay,
                { closingDay = it.filter(Char::isDigit).take(2) },
                s.ledger.closingDay,
                modifier = Modifier.weight(1f),
                isError = attemptedSave && closingInvalid,
                keyboardType = KeyboardType.Number,
            )
            CompactInput(
                dueDay,
                { dueDay = it.filter(Char::isDigit).take(2) },
                s.ledger.dueDay,
                modifier = Modifier.weight(1f),
                isError = attemptedSave && dueInvalid,
                keyboardType = KeyboardType.Number,
            )
        }
        CompactPrimaryButton(
            s.add,
            enabled = canSave,
            compact = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                attemptedSave = true
                if (!canSave) return@CompactPrimaryButton
                onSave(name.trim(), closingInt.coerceIn(1, 31), dueInt.coerceIn(1, 31))
            },
        )
    }
}

@Composable
private fun SubscriptionFormDialog(
    s: AppStrings,
    state: MainState,
    submitLabel: String,
    initialName: String,
    initialAmountCents: String,
    initialBillingDay: String,
    initialCategoryId: String?,
    initialEndYearMonth: YearMonth?,
    initialMatchKeyword: String?,
    initialBillingMode: SubscriptionBillingMode,
    initialCreditCardId: String?,
    onDismiss: () -> Unit,
    onAddCategory: (String, ((String) -> Unit)?) -> Unit,
    onUpdateCategory: (String, String, ((Boolean) -> Unit)?) -> Unit,
    onDeleteCategory: (String, ((Boolean, Long) -> Unit)?) -> Unit,
    onSubmit: (String, Long, Int, String, YearMonth?, String?, SubscriptionBillingMode, String?) -> Unit,
) {
    var description by remember(initialName) { mutableStateOf(initialName) }
    var amountCentsDigits by remember(initialAmountCents) { mutableStateOf(initialAmountCents) }
    var day by remember(initialBillingDay) { mutableStateOf(initialBillingDay) }
    var selectedCategoryId by remember(initialCategoryId) { mutableStateOf(initialCategoryId) }
    var endMonthText by remember(initialEndYearMonth) { mutableStateOf(initialEndYearMonth?.toString().orEmpty()) }
    var matchKeyword by remember(initialMatchKeyword) { mutableStateOf(initialMatchKeyword.orEmpty()) }
    var selectedBillingMode by remember(initialBillingMode) { mutableStateOf(initialBillingMode) }
    var selectedCreditCardId by remember(initialCreditCardId) { mutableStateOf(initialCreditCardId) }
    var attemptedSave by remember { mutableStateOf(false) }

    val activeCreditCards = remember(state.creditCards) { state.creditCards.filter { it.active } }

    val selectedCategory = state.categories.firstOrNull { it.id == selectedCategoryId }
    val amountCents = amountCentsDigits.toLongOrNull() ?: 0L
    val dayInt = day.toIntOrNull() ?: 0
    val parsedEndMonth =
        endMonthText.trim().takeIf(String::isNotBlank)?.let { raw ->
            runCatching { YearMonth.parse(raw) }.getOrNull()
        }
    val endMonthInvalid = endMonthText.isNotBlank() && parsedEndMonth == null
    val descriptionInvalid = description.isBlank()
    val amountInvalid = amountCents <= 0L
    val dayInvalid = dayInt !in 1..31
    val categoryInvalid = selectedCategory == null
    val canSave = !descriptionInvalid && !amountInvalid && !dayInvalid && !categoryInvalid && !endMonthInvalid

    AppDialog(
        title = s.subscriptions,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 420.dp,
        onDismissRequest = onDismiss,
    ) {
        CompactInput(description, { description = it }, s.description, isError = attemptedSave && descriptionInvalid)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactMoneyInput(
                amountCentsDigits,
                { amountCentsDigits = it.filter(Char::isDigit) },
                s.amount,
                modifier = Modifier.weight(1f),
                isError = attemptedSave && amountInvalid,
            )
            CompactInput(
                day,
                { day = it.filter(Char::isDigit).take(2) },
                s.ledger.billingDay,
                modifier = Modifier.width(78.dp),
                isError = attemptedSave && dayInvalid,
                keyboardType = KeyboardType.Number,
            )
        }
        CompactInput(
            value = endMonthText,
            onValueChange = { endMonthText = it.filter { ch -> ch.isDigit() || ch == '-' }.take(7) },
            label = s.v32.subscriptionEndMonthLabel,
            isError = attemptedSave && endMonthInvalid,
            keyboardType = KeyboardType.Ascii,
        )
        CompactInput(
            value = matchKeyword,
            onValueChange = { matchKeyword = it.take(80) },
            label = s.v32.subscriptionMatchKeywordLabel,
        )
        CategoryPicker(
            s = s,
            categories = state.categories,
            selectedCategoryId = selectedCategoryId,
            onSelectCategory = { selectedCategoryId = it },
            onAddCategory = onAddCategory,
            onUpdateCategory = onUpdateCategory,
            onDeleteCategory = onDeleteCategory,
            isError = attemptedSave && categoryInvalid,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = s.v38.plannedExpenseCardLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactPrimaryButton(
                    text = s.v38.subscriptionBillingAuto,
                    compact = true,
                    subtle = selectedBillingMode != SubscriptionBillingMode.AUTO,
                    squared = true,
                    onClick = {
                        selectedBillingMode = SubscriptionBillingMode.AUTO
                        selectedCreditCardId = null
                    },
                )
                CompactPrimaryButton(
                    text = s.v38.plannedExpenseNoCard,
                    compact = true,
                    subtle = selectedBillingMode != SubscriptionBillingMode.ACCOUNT,
                    squared = true,
                    onClick = {
                        selectedBillingMode = SubscriptionBillingMode.ACCOUNT
                        selectedCreditCardId = null
                    },
                )
                activeCreditCards.forEach { card ->
                    CompactPrimaryButton(
                        text = card.name,
                        compact = true,
                        subtle = !(selectedBillingMode == SubscriptionBillingMode.CARD && selectedCreditCardId == card.id),
                        squared = true,
                        onClick = {
                            selectedBillingMode = SubscriptionBillingMode.CARD
                            selectedCreditCardId = card.id
                        },
                    )
                }
            }
        }
        CompactPrimaryButton(
            submitLabel,
            enabled = canSave,
            compact = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                attemptedSave = true
                if (!canSave) return@CompactPrimaryButton
                val category = selectedCategory
                onSubmit(
                    description,
                    amountCents,
                    dayInt.coerceIn(1, 31),
                    category.id,
                    parsedEndMonth,
                    matchKeyword.trim().takeIf(String::isNotBlank),
                    selectedBillingMode,
                    selectedCreditCardId.takeIf { selectedBillingMode == SubscriptionBillingMode.CARD },
                )
            },
        )
    }
}

@Composable
private fun InstallmentFormDialog(
    s: AppStrings,
    state: MainState,
    submitLabel: String,
    initialName: String,
    initialTotalAmountCents: String,
    initialTotalInstallments: String,
    initialCategoryId: String?,
    initialCreditCardId: String?,
    onDismiss: () -> Unit,
    onAddCategory: (String, ((String) -> Unit)?) -> Unit,
    onUpdateCategory: (String, String, ((Boolean) -> Unit)?) -> Unit,
    onDeleteCategory: (String, ((Boolean, Long) -> Unit)?) -> Unit,
    onSubmit: (String, Long, Int, String, String?) -> Unit,
) {
    var description by remember(initialName) { mutableStateOf(initialName) }
    var amountCentsDigits by remember(initialTotalAmountCents) { mutableStateOf(initialTotalAmountCents) }
    var total by remember(initialTotalInstallments) { mutableStateOf(initialTotalInstallments) }
    var selectedCategoryId by remember(initialCategoryId) { mutableStateOf(initialCategoryId) }
    var selectedCreditCardId by remember(initialCreditCardId) { mutableStateOf(initialCreditCardId) }
    var attemptedSave by remember { mutableStateOf(false) }

    val activeCreditCards = remember(state.creditCards) { state.creditCards.filter { it.active } }
    val selectedCategory = state.categories.firstOrNull { it.id == selectedCategoryId }
    val totalAmountCents = amountCentsDigits.toLongOrNull() ?: 0L
    val totalInstallments = total.toIntOrNull() ?: 0
    val descriptionInvalid = description.isBlank()
    val amountInvalid = totalAmountCents <= 0L
    val totalInvalid = totalInstallments !in 1..360
    val categoryInvalid = selectedCategory == null
    val canSave = !descriptionInvalid && !amountInvalid && !totalInvalid && !categoryInvalid

    AppDialog(
        title = s.installments,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 420.dp,
        onDismissRequest = onDismiss,
    ) {
        CompactInput(description, { description = it }, s.description, isError = attemptedSave && descriptionInvalid)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactMoneyInput(
                amountCentsDigits,
                { amountCentsDigits = it.filter(Char::isDigit) },
                s.totalAmount,
                modifier = Modifier.weight(1f),
                isError = attemptedSave && amountInvalid,
            )
            CompactInput(
                total,
                { total = it.filter(Char::isDigit).take(3) },
                s.months,
                modifier = Modifier.width(86.dp),
                isError = attemptedSave && totalInvalid,
                keyboardType = KeyboardType.Number,
            )
        }
        CategoryPicker(
            s = s,
            categories = state.categories,
            selectedCategoryId = selectedCategoryId,
            onSelectCategory = { selectedCategoryId = it },
            onAddCategory = onAddCategory,
            onUpdateCategory = onUpdateCategory,
            onDeleteCategory = onDeleteCategory,
            isError = attemptedSave && categoryInvalid,
        )
        if (activeCreditCards.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = s.v38.plannedExpenseCardLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CompactPrimaryButton(
                        text = s.v38.plannedExpenseNoCard,
                        compact = true,
                        subtle = selectedCreditCardId != null,
                        squared = true,
                        onClick = { selectedCreditCardId = null },
                    )
                    activeCreditCards.forEach { card ->
                        CompactPrimaryButton(
                            text = card.name,
                            compact = true,
                            subtle = card.id != selectedCreditCardId,
                            squared = true,
                            onClick = { selectedCreditCardId = card.id },
                        )
                    }
                }
            }
        }
        CompactPrimaryButton(
            submitLabel,
            enabled = canSave,
            compact = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                attemptedSave = true
                if (!canSave) return@CompactPrimaryButton
                val category = selectedCategory
                onSubmit(
                    description,
                    totalAmountCents,
                    totalInstallments.coerceIn(1, 360),
                    category.id,
                    selectedCreditCardId,
                )
            },
        )
    }
}
