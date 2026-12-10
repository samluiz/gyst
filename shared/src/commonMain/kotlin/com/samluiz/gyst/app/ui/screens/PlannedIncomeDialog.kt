package com.samluiz.gyst.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.YearMonth

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlannedIncomeFormDialog(
    s: AppStrings,
    title: String,
    submitLabel: String,
    currentMonth: YearMonth,
    initialName: String = "",
    initialAmountCents: String = "",
    initialRecurringMonthly: Boolean = true,
    initialExpectedDay: String = "5",
    initialStartYearMonth: YearMonth = currentMonth,
    initialEndYearMonth: YearMonth? = null,
    initialNote: String = "",
    allowCycleOverride: Boolean = false,
    onDismiss: () -> Unit,
    onSaveForCycleOnly: ((amountCents: Long) -> Unit)? = null,
    onSave: (
        name: String,
        amountCents: Long,
        recurringMonthly: Boolean,
        expectedDay: Int,
        startYearMonth: YearMonth,
        endYearMonth: YearMonth?,
        note: String?,
    ) -> Unit,
) {
    val supportsCycleScope = allowCycleOverride && initialRecurringMonthly && onSaveForCycleOnly != null
    var editOnlyThisCycle by remember(supportsCycleScope, currentMonth) { mutableStateOf(supportsCycleScope) }
    var name by remember(initialName) { mutableStateOf(initialName) }
    var amountDigits by remember(initialAmountCents) { mutableStateOf(initialAmountCents) }
    var recurringMonthly by remember(initialRecurringMonthly) { mutableStateOf(initialRecurringMonthly) }
    var dayText by remember(initialExpectedDay) { mutableStateOf(initialExpectedDay) }
    var endMonthText by remember(initialEndYearMonth) { mutableStateOf(initialEndYearMonth?.toString().orEmpty()) }
    var note by remember(initialNote) { mutableStateOf(initialNote) }
    var attemptedSave by remember { mutableStateOf(false) }

    val amountCents = amountDigits.toLongOrNull() ?: 0L
    val dayInt = dayText.toIntOrNull() ?: 0
    val parsedEndMonth =
        if (recurringMonthly) {
            endMonthText.trim().takeIf(String::isNotBlank)?.let { raw ->
                runCatching { YearMonth.parse(raw) }.getOrNull()
            }
        } else {
            null
        }
    val nameInvalid = name.isBlank()
    val amountInvalid = amountCents <= 0L
    val dayInvalid = dayInt !in 1..31
    val endMonthInvalid = recurringMonthly && endMonthText.isNotBlank() && parsedEndMonth == null
    val canSave =
        if (editOnlyThisCycle) {
            !amountInvalid
        } else {
            !nameInvalid && !amountInvalid && !dayInvalid && !endMonthInvalid
        }

    AppDialog(
        title = title,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 420.dp,
        onDismissRequest = onDismiss,
    ) {
        if (supportsCycleScope) {
            val monthLabel = formatYearMonthHuman(currentMonth, s.languageCode)
            Text(
                text = s.v38.plannedIncomeEditScopeLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppToggleChip(
                    selected = editOnlyThisCycle,
                    onClick = { editOnlyThisCycle = true },
                    text = s.v38.plannedIncomeEditScopeOnlyThis.replace("{month}", monthLabel),
                )
                AppToggleChip(
                    selected = !editOnlyThisCycle,
                    onClick = { editOnlyThisCycle = false },
                    text = s.v38.plannedIncomeEditScopeAll,
                )
            }
        }
        if (editOnlyThisCycle) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            CompactMoneyInput(
                centsDigits = amountDigits,
                onCentsDigitsChange = { amountDigits = it.filter(Char::isDigit) },
                label = s.amount,
                modifier = Modifier.fillMaxWidth(),
                isError = attemptedSave && amountInvalid,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppToggleChip(
                    selected = recurringMonthly,
                    onClick = { recurringMonthly = true },
                    text = s.v38.plannedIncomeFixedLabel,
                )
                AppToggleChip(
                    selected = !recurringMonthly,
                    onClick = { recurringMonthly = false },
                    text = s.v38.plannedIncomeOneTimeLabel,
                )
            }
            CompactInput(
                value = name,
                onValueChange = { name = it },
                label = s.description,
                isError = attemptedSave && nameInvalid,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactMoneyInput(
                    centsDigits = amountDigits,
                    onCentsDigitsChange = { amountDigits = it.filter(Char::isDigit) },
                    label = s.amount,
                    modifier = Modifier.weight(1f),
                    isError = attemptedSave && amountInvalid,
                )
                CompactInput(
                    value = dayText,
                    onValueChange = { dayText = it.filter(Char::isDigit).take(2) },
                    label = s.v38.plannedIncomeDayLabel,
                    modifier = Modifier.width(104.dp),
                    isError = attemptedSave && dayInvalid,
                    keyboardType = KeyboardType.Number,
                )
            }
            if (recurringMonthly) {
                CompactInput(
                    value = endMonthText,
                    onValueChange = { endMonthText = it.filter { ch -> ch.isDigit() || ch == '-' }.take(7) },
                    label = s.v38.plannedIncomeEndMonthLabel,
                    isError = attemptedSave && endMonthInvalid,
                    keyboardType = KeyboardType.Ascii,
                )
            }
            CompactInput(
                value = note,
                onValueChange = { note = it },
                label = s.description,
            )
        }
        CompactPrimaryButton(
            text = submitLabel,
            enabled = canSave,
            compact = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                attemptedSave = true
                if (!canSave) return@CompactPrimaryButton
                if (editOnlyThisCycle && onSaveForCycleOnly != null) {
                    onSaveForCycleOnly(amountCents)
                } else {
                    onSave(
                        name.trim(),
                        amountCents,
                        recurringMonthly,
                        dayInt.coerceIn(1, 31),
                        initialStartYearMonth,
                        parsedEndMonth,
                        note.trim().takeIf(String::isNotBlank),
                    )
                }
            },
        )
    }
}
