package com.samluiz.gyst.domain.service

import com.samluiz.gyst.domain.importer.ParsedStatementRow
import com.samluiz.gyst.domain.importer.StatementFormat
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.PaymentMethod
import kotlinx.coroutines.flow.StateFlow

data class StatementImportReviewItem(
    val row: ParsedStatementRow,
    val selected: Boolean,
    val categoryId: String?,
    val paymentMethod: PaymentMethod,
    val creditCardId: String? = null,
    val kind: StatementRowKind = row.kind,
    val isPossibleDuplicate: Boolean = false,
)

data class StatementImportState(
    val isAvailable: Boolean = false,
    val isBusy: Boolean = false,
    val fileName: String? = null,
    val format: StatementFormat? = null,
    val items: List<StatementImportReviewItem> = emptyList(),
    val skippedLines: Int = 0,
    val importedExpensesCount: Int = 0,
    val importedIncomesCount: Int = 0,
    val completed: Boolean = false,
    val errorMessage: String? = null,
) {
    val selectedCount: Int
        get() = items.count { it.selected }

    val duplicateCount: Int
        get() = items.count { it.isPossibleDuplicate }

    val hasCreditRows: Boolean
        get() = items.any { it.kind == StatementRowKind.EXPENSE && it.paymentMethod == PaymentMethod.CREDIT }
}

interface StatementImportService {
    val state: StateFlow<StatementImportState>

    suspend fun pickAndParseFile()

    fun toggleItem(rowId: String)

    fun setAllSelected(selected: Boolean)

    fun updateItemCategory(
        rowId: String,
        categoryId: String,
    )

    fun updateItemPaymentMethod(
        rowId: String,
        method: PaymentMethod,
        creditCardId: String? = null,
    )

    fun updateItemKind(
        rowId: String,
        kind: StatementRowKind,
    )

    fun applyCreditCardToCreditRows(creditCardId: String?)

    suspend fun importSelected(): Boolean

    fun reset()
}
