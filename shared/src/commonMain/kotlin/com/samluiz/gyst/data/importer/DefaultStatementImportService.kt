package com.samluiz.gyst.data.importer

import com.samluiz.gyst.domain.importer.CsvStatementParser
import com.samluiz.gyst.domain.importer.MerchantCategoryMatcher
import com.samluiz.gyst.domain.importer.OfxStatementParser
import com.samluiz.gyst.domain.importer.ParsedStatementRow
import com.samluiz.gyst.domain.importer.StatementFilePickResult
import com.samluiz.gyst.domain.importer.StatementFilePickerService
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.service.StatementImportReviewItem
import com.samluiz.gyst.domain.service.StatementImportService
import com.samluiz.gyst.domain.service.StatementImportState
import com.samluiz.gyst.domain.usecase.id
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant

class DefaultStatementImportService(
    private val filePicker: StatementFilePickerService,
    private val categoryRepository: CategoryRepository,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val ofxParser: OfxStatementParser = OfxStatementParser(),
    private val csvParser: CsvStatementParser = CsvStatementParser(),
    private val now: () -> Instant = { Clock.System.now() },
    private val idFactory: (String) -> String = ::id,
) : StatementImportService {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(StatementImportState(isAvailable = filePicker.isAvailable))
    override val state: StateFlow<StatementImportState> = mutableState.asStateFlow()

    override suspend fun pickAndParseFile() {
        mutex.withLock {
            if (!filePicker.isAvailable) {
                mutableState.update { it.copy(errorMessage = "unsupported") }
                return
            }
            mutableState.update { it.copy(isBusy = true, errorMessage = null, completed = false) }
            when (val pick = filePicker.pickStatementFile()) {
                StatementFilePickResult.Cancelled -> mutableState.update { it.copy(isBusy = false) }
                is StatementFilePickResult.Failed ->
                    mutableState.update { it.copy(isBusy = false, errorMessage = pick.message) }
                is StatementFilePickResult.Selected -> parsePayload(pick.payload.fileName, pick.payload.content)
            }
        }
    }

    internal suspend fun parsePayload(
        fileName: String,
        content: String,
    ) {
        val parsed =
            if (ofxParser.canParse(fileName, content)) {
                ofxParser.parse(content)
            } else {
                csvParser.parse(content, fileName)
            }
        if (parsed.rows.isEmpty()) {
            mutableState.update {
                it.copy(
                    isBusy = false,
                    fileName = fileName,
                    format = parsed.format,
                    items = emptyList(),
                    skippedLines = parsed.skippedLines,
                    errorMessage = "empty",
                )
            }
            return
        }

        val categories = categoryRepository.list()
        val fallbackCategoryId = categories.firstOrNull()?.id
        val relevantMonths =
            parsed.rows
                .map { YearMonth.fromDate(it.date) }
                .distinct()
        val historyMonths =
            (relevantMonths + relevantMonths.map { it.plusMonths(-1) }).distinct()
        val existingExpenses = historyMonths.flatMap { month -> expenseRepository.byMonth(month) }
        val existingIncomes = relevantMonths.flatMap { month -> incomeRepository.byMonth(month) }
        val matcher = MerchantCategoryMatcher(existingExpenses, categories)

        val reviewItems =
            parsed.rows.map { row ->
                val duplicate = isDuplicateRow(row, existingExpenses, existingIncomes)
                val categoryId =
                    if (row.kind == StatementRowKind.EXPENSE) {
                        matchCategoryFromHint(row.categoryHint, categories)
                            ?: matcher.matchCategoryId(description = row.description)
                            ?: fallbackCategoryId
                    } else {
                        null
                    }
                StatementImportReviewItem(
                    row = row,
                    selected = !duplicate && !isInvoicePaymentNoise(row),
                    categoryId = categoryId,
                    paymentMethod = row.paymentMethod,
                    creditCardId = null,
                    kind = row.kind,
                    isPossibleDuplicate = duplicate,
                )
            }

        mutableState.value =
            StatementImportState(
                isAvailable = filePicker.isAvailable,
                isBusy = false,
                fileName = fileName,
                format = parsed.format,
                items = reviewItems,
                skippedLines = parsed.skippedLines,
                completed = false,
                errorMessage = null,
            )
    }

    override fun toggleItem(rowId: String) {
        mutableState.update { current ->
            current.copy(
                items =
                    current.items.map { item ->
                        if (item.row.rowId == rowId) item.copy(selected = !item.selected) else item
                    },
            )
        }
    }

    override fun setAllSelected(selected: Boolean) {
        mutableState.update { current ->
            current.copy(items = current.items.map { it.copy(selected = selected) })
        }
    }

    override fun updateItemCategory(
        rowId: String,
        categoryId: String,
    ) {
        mutableState.update { current ->
            current.copy(
                items =
                    current.items.map { item ->
                        if (item.row.rowId == rowId) item.copy(categoryId = categoryId) else item
                    },
            )
        }
    }

    override fun updateItemPaymentMethod(
        rowId: String,
        method: PaymentMethod,
        creditCardId: String?,
    ) {
        mutableState.update { current ->
            current.copy(
                items =
                    current.items.map { item ->
                        if (item.row.rowId == rowId) {
                            item.copy(
                                paymentMethod = method,
                                creditCardId = creditCardId.takeIf { method == PaymentMethod.CREDIT },
                            )
                        } else {
                            item
                        }
                    },
            )
        }
    }

    override fun updateItemKind(
        rowId: String,
        kind: StatementRowKind,
    ) {
        mutableState.update { current ->
            current.copy(
                items =
                    current.items.map { item ->
                        if (item.row.rowId == rowId) item.copy(kind = kind) else item
                    },
            )
        }
    }

    override fun applyCreditCardToCreditRows(creditCardId: String?) {
        mutableState.update { current ->
            current.copy(
                items =
                    current.items.map { item ->
                        if (item.kind == StatementRowKind.EXPENSE && item.paymentMethod == PaymentMethod.CREDIT) {
                            item.copy(creditCardId = creditCardId)
                        } else {
                            item
                        }
                    },
            )
        }
    }

    override suspend fun importSelected(): Boolean =
        mutex.withLock {
            val selectedItems = mutableState.value.items.filter { it.selected }
            if (selectedItems.isEmpty()) return@withLock false
            mutableState.update { it.copy(isBusy = true, errorMessage = null) }
            val fallbackCategoryId = categoryRepository.list().firstOrNull()?.id
            val createdAt = now()
            var importedExpenses = 0
            var importedIncomes = 0
            selectedItems.forEach { item ->
                when (item.kind) {
                    StatementRowKind.EXPENSE -> {
                        val categoryId = item.categoryId ?: fallbackCategoryId ?: return@forEach
                        expenseRepository.upsert(
                            Expense(
                                id = idFactory("exp"),
                                occurredAt = item.row.date,
                                amountCents = item.row.amountCents,
                                categoryId = categoryId,
                                note = item.row.description,
                                merchant = item.row.description,
                                paymentMethod = item.paymentMethod,
                                recurrenceType = RecurrenceType.ONE_TIME,
                                createdAt = createdAt,
                                creditCardId = item.creditCardId.takeIf { item.paymentMethod == PaymentMethod.CREDIT },
                            ),
                        )
                        importedExpenses++
                    }
                    StatementRowKind.INCOME, StatementRowKind.REFUND -> {
                        incomeRepository.upsert(
                            IncomeEntry(
                                id = idFactory("inc"),
                                receivedAt = item.row.date,
                                amountCents = item.row.amountCents,
                                description = item.row.description,
                                kind = if (item.kind == StatementRowKind.REFUND) IncomeKind.REFUND else IncomeKind.INCOME,
                                createdAt = createdAt,
                            ),
                        )
                        importedIncomes++
                    }
                }
            }
            mutableState.update {
                it.copy(
                    isBusy = false,
                    importedExpensesCount = importedExpenses,
                    importedIncomesCount = importedIncomes,
                    completed = true,
                )
            }
            importedExpenses + importedIncomes > 0
        }

    override fun reset() {
        mutableState.value = StatementImportState(isAvailable = filePicker.isAvailable)
    }

    private fun isDuplicateRow(
        row: ParsedStatementRow,
        existingExpenses: List<Expense>,
        existingIncomes: List<IncomeEntry>,
    ): Boolean {
        val normalizedDesc = normalizeTransactionText(row.description)
        return when (row.kind) {
            StatementRowKind.EXPENSE ->
                existingExpenses.any { existing ->
                    existing.amountCents == row.amountCents &&
                        daysApart(existing.occurredAt, row.date) <= 1 &&
                        (
                            existing.occurredAt == row.date ||
                                normalizeTransactionText(existing.displayDescription().orEmpty()) == normalizedDesc
                        )
                }
            StatementRowKind.INCOME, StatementRowKind.REFUND ->
                existingIncomes.any { existing ->
                    existing.amountCents == row.amountCents &&
                        daysApart(existing.receivedAt, row.date) <= 1
                }
        }
    }

    private fun isInvoicePaymentNoise(row: ParsedStatementRow): Boolean {
        if (!row.isCreditCardStatement || row.kind == StatementRowKind.EXPENSE) return false
        val normalized = normalizeTransactionText(row.description)
        return normalized.contains("pagamento recebido") || normalized.contains("pagamento de fatura")
    }

    private fun matchCategoryFromHint(
        hint: String?,
        categories: List<Category>,
    ): String? {
        val normalizedHint = hint?.let(::normalizeTransactionText)?.takeIf(String::isNotBlank) ?: return null
        return categories.firstOrNull { normalizeTransactionText(it.name) == normalizedHint }?.id
            ?: categories.firstOrNull { cat ->
                val normCat = normalizeTransactionText(cat.name)
                normCat.length >= 3 && (normalizedHint.contains(normCat) || normCat.contains(normalizedHint))
            }?.id
    }

    private fun daysApart(
        a: LocalDate,
        b: LocalDate,
    ): Int = abs((a.toEpochDays() - b.toEpochDays()).toInt())
}
