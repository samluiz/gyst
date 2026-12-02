package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.importer.MerchantCategoryMatcher
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.importer.inferStatementPaymentMethod
import com.samluiz.gyst.domain.importer.isRefundSignal
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.usecase.DetectedOpenFinanceInstallment
import kotlinx.datetime.LocalDate
import kotlin.math.abs

/**
 * Pure domain mapper that turns raw Open Finance transactions into deduplicated, categorized,
 * noise-filtered, transfer-aware, and commitment-reconciled review items.
 */
object OpenFinanceTransactionMapper {
    fun buildReviewItems(
        transactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        alreadyImportedExternalIds: Set<String>,
        existingExpenses: List<Expense>,
        existingIncomes: List<IncomeEntry>,
        categories: List<Category>,
        hasConnectedCreditCard: Boolean,
        dueScheduleItems: List<PaymentScheduleItem> = emptyList(),
        commitmentNamesByRefId: Map<String, String> = emptyMap(),
        today: LocalDate? = null,
    ): List<OpenFinanceReviewItem> {
        val matcher = MerchantCategoryMatcher(existingExpenses, categories)
        val fallbackCategoryId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)
        val seenExternalIds = alreadyImportedExternalIds.toMutableSet()

        // Ignore PENDING authorizations and future-dated scheduled debits so neither pre-auths
        // nor scheduled future payments inflate actual posted expenses.
        val posted =
            transactions
                .filter { tx ->
                    tx.amountCents > 0L &&
                        !tx.status.equals("PENDING", ignoreCase = true) &&
                        (today == null || tx.date <= today)
                }
                .sortedByDescending { it.date }

        val internalTransferIds = detectInternalTransferExternalIds(posted)
        val remainingDueSchedules =
            dueScheduleItems
                .filter { it.status == ScheduleStatus.DUE }
                .toMutableList()

        return posted.mapNotNull { tx ->
            if (!seenExternalIds.add(tx.externalId)) return@mapNotNull null

            val account = accountsById[tx.accountId]
            val isCreditAccount = tx.accountType == OpenFinanceAccountType.CREDIT
            val displayDescription = formatDisplayDescription(tx)
            val kind = classifyKind(tx, isCreditAccount)
            val invoiceNoise = isInvoicePaymentNoise(tx, isCreditAccount, hasConnectedCreditCard)
            val internalTransfer =
                tx.externalId in internalTransferIds ||
                    (!isCreditAccount && isExplicitInternalTransferSignal(tx.description))
            val duplicate = isHeuristicDuplicate(tx, displayDescription, kind, existingExpenses, existingIncomes)
            val paymentMethod =
                if (isCreditAccount) {
                    PaymentMethod.CREDIT
                } else {
                    inferStatementPaymentMethod(displayDescription, isCreditCard = false)
                }

            val matchedSchedule =
                if (kind == StatementRowKind.EXPENSE && !duplicate && !invoiceNoise && !internalTransfer) {
                    claimMatchingScheduleItem(
                        tx = tx,
                        displayDescription = displayDescription,
                        remainingDueSchedules = remainingDueSchedules,
                        commitmentNamesByRefId = commitmentNamesByRefId,
                    )
                } else {
                    null
                }

            val categoryId =
                if (kind == StatementRowKind.EXPENSE) {
                    matchedSchedule?.categoryId
                        ?: matcher.matchCategoryId(description = displayDescription)
                        ?: BrazilianMerchantBrain.suggestCategoryId(
                            description = "${tx.descriptionRaw ?: tx.description} $displayDescription",
                            merchantName = tx.merchantName ?: tx.merchantBusinessName,
                            categories = categories,
                        )
                        ?: matchProviderCategory(tx.providerCategory, categories)
                        ?: fallbackCategoryId
                } else {
                    null
                }
            val creditCardId =
                if (isCreditAccount && kind == StatementRowKind.EXPENSE) {
                    account?.mappedCreditCardId
                } else {
                    null
                }

            OpenFinanceReviewItem(
                transaction = tx.copy(description = displayDescription),
                selected = !duplicate && !invoiceNoise && !internalTransfer,
                kind = kind,
                categoryId = categoryId,
                paymentMethod = paymentMethod,
                creditCardId = creditCardId,
                isPossibleDuplicate = duplicate,
                isInvoiceNoise = invoiceNoise,
                isInternalTransfer = internalTransfer,
                matchedScheduleItemId = matchedSchedule?.id,
            )
        }
    }

    /**
     * Extracts future-dated scheduled bank debits (`date > today`, e.g. `Pagamento agendado`) so
     * they surface in Upcoming Bills without being counted as already-spent expenses.
     */
    fun extractUpcomingScheduledDebits(
        transactions: List<OpenFinanceTransaction>,
        today: LocalDate,
        hasConnectedCreditCard: Boolean,
    ): List<OpenFinanceUpcomingDebit> =
        transactions
            .asSequence()
            .filter { tx ->
                tx.amountCents > 0L &&
                    tx.date > today &&
                    tx.accountType == OpenFinanceAccountType.BANK &&
                    tx.direction == OpenFinanceDirection.DEBIT &&
                    !isInvoicePaymentNoise(tx, isCreditAccount = false, hasConnectedCreditCard = hasConnectedCreditCard) &&
                    !isExplicitInternalTransferSignal(tx.description)
            }
            .distinctBy { it.externalId }
            .sortedBy { it.date }
            .map { tx ->
                OpenFinanceUpcomingDebit(
                    externalId = tx.externalId,
                    accountId = tx.accountId,
                    institutionName = tx.institutionName,
                    date = tx.date,
                    description = tx.description.trim().ifBlank { tx.institutionName },
                    amountCents = tx.amountCents,
                )
            }
            .toList()

    /**
     * Detects active credit card installments directly from Pluggy's structured `creditCardMetadata`
     * across BOTH `POSTED` and `PENDING` transactions (so future installments exposed by Brazilian
     * banks as `PENDING` are captured for forecasting without entering posted expenses).
     */
    fun detectStructuredInstallments(
        transactions: List<OpenFinanceTransaction>,
        existingPlans: List<InstallmentPlan>,
        accountsById: Map<String, OpenFinanceAccount>,
        fallbackCategoryId: String?,
        currentMonth: YearMonth,
    ): List<DetectedOpenFinanceInstallment> {
        val fallbackCat = fallbackCategoryId ?: return emptyList()
        val existingNorm =
            existingPlans
                .filter { it.active }
                .map { normalizeTransactionText(it.name) to it.monthlyAmountCents }
        val byKey = linkedMapOf<String, DetectedOpenFinanceInstallment>()

        transactions
            .filter {
                it.accountType == OpenFinanceAccountType.CREDIT &&
                    it.direction == OpenFinanceDirection.DEBIT &&
                    it.amountCents > 0L
            }
            .sortedByDescending { it.date }
            .forEach { tx ->
                val rawDesc = formatDisplayDescription(tx)
                val parsedPair =
                    if (tx.installmentNumber != null && tx.totalInstallments != null) {
                        tx.installmentNumber to tx.totalInstallments
                    } else {
                        val m = STRUCTURED_INSTALLMENT_REGEX.find(rawDesc) ?: return@forEach
                        val n = (m.groupValues[1].ifBlank { m.groupValues[3] }).toIntOrNull() ?: return@forEach
                        val t = (m.groupValues[2].ifBlank { m.groupValues[4] }).toIntOrNull() ?: return@forEach
                        n to t
                    }
                val num = parsedPair.first
                val total = parsedPair.second
                if (total < 2 || total > 48 || num < 1 || num >= total) return@forEach

                val cleanName =
                    rawDesc
                        .replace(STRUCTURED_INSTALLMENT_REGEX, "")
                        .replace(Regex("\\s{2,}"), " ")
                        .trim(' ', '-', '/', '(', ')')
                        .ifBlank { tx.description }
                val normName = normalizeTransactionText(cleanName)
                val txMonth = YearMonth.fromDate(tx.date)
                val startMonth = txMonth.plusMonths(-(num - 1))
                val endMonth = startMonth.plusMonths(total - 1)
                if (endMonth < currentMonth) return@forEach

                val alreadyTracked =
                    existingNorm.any { (existingName, existingAmount) ->
                        (existingName == normName || existingName.contains(normName) || normName.contains(existingName)) &&
                            abs(existingAmount - tx.amountCents) <= SCHEDULE_AMOUNT_TOLERANCE_CENTS
                    }
                if (alreadyTracked) return@forEach

                val remaining =
                    ((endMonth.year - currentMonth.year) * 12 + (endMonth.month - currentMonth.month) + 1)
                        .coerceIn(1, total)
                val key = "$normName|$total|${tx.amountCents}"
                if (key !in byKey) {
                    byKey[key] =
                        DetectedOpenFinanceInstallment(
                            key = key,
                            name = cleanName,
                            monthlyAmountCents = tx.amountCents,
                            currentInstallment = num,
                            totalInstallments = total,
                            remainingInstallments = remaining,
                            startYearMonth = startMonth,
                            endYearMonth = endMonth,
                            categoryId = fallbackCat,
                            creditCardId = accountsById[tx.accountId]?.mappedCreditCardId,
                        )
                }
            }
        return byKey.values.toList()
    }

    /**
     * Pairs outgoing `BANK` DEBITs with incoming `BANK` CREDITs across DIFFERENT connected accounts
     * with the exact same amount within ±2 days (e.g. Pix from Caixa -> Nubank) so moving money
     * between own accounts never inflates income or expenses.
     */
    internal fun detectInternalTransferExternalIds(transactions: List<OpenFinanceTransaction>): Set<String> {
        val bankDebits = transactions.filter { it.accountType == OpenFinanceAccountType.BANK && it.direction == OpenFinanceDirection.DEBIT }
        val bankCredits =
            transactions
                .filter { it.accountType == OpenFinanceAccountType.BANK && it.direction == OpenFinanceDirection.CREDIT }
                .toMutableList()
        val paired = mutableSetOf<String>()
        bankDebits.forEach { debit ->
            val matchIndex =
                bankCredits.indexOfFirst { credit ->
                    credit.accountId != debit.accountId &&
                        credit.amountCents == debit.amountCents &&
                        daysApart(credit.date, debit.date) <= INTERNAL_TRANSFER_WINDOW_DAYS
                }
            if (matchIndex >= 0) {
                val credit = bankCredits.removeAt(matchIndex)
                paired += debit.externalId
                paired += credit.externalId
            }
        }
        return paired
    }

    private fun claimMatchingScheduleItem(
        tx: OpenFinanceTransaction,
        displayDescription: String,
        remainingDueSchedules: MutableList<PaymentScheduleItem>,
        commitmentNamesByRefId: Map<String, String>,
    ): PaymentScheduleItem? {
        val txMonth = YearMonth.fromDate(tx.date)
        val sameMonthDue = remainingDueSchedules.filter { YearMonth.fromDate(it.dueDate) == txMonth }
        if (sameMonthDue.isEmpty()) return null

        val descTokens = meaningfulTokens(displayDescription)
        val byNameAndAmount =
            sameMonthDue.firstOrNull { schedule ->
                val name = commitmentNamesByRefId[schedule.refId].orEmpty()
                val nameTokens = meaningfulTokens(name)
                val nameOverlap = nameTokens.isNotEmpty() && nameTokens.any { it in descTokens }
                nameOverlap && abs(schedule.amountCents - tx.amountCents) <= SCHEDULE_AMOUNT_TOLERANCE_CENTS
            }
        val matched =
            byNameAndAmount ?: sameMonthDue.singleOrNull { schedule ->
                schedule.amountCents == tx.amountCents
            }
        if (matched != null) {
            remainingDueSchedules.remove(matched)
        }
        return matched
    }

    internal fun formatDisplayDescription(tx: OpenFinanceTransaction): String {
        val raw = tx.description.trim().ifBlank { tx.institutionName }
        val base =
            MerchantCleaner.cleanDisplayTitle(
                rawDescription = raw,
                merchantName = tx.merchantName,
                counterpartyName = tx.counterpartyName,
                isPixIncome = tx.direction == OpenFinanceDirection.CREDIT && tx.operationType.equals("PIX", ignoreCase = true),
            ).ifBlank { raw }
        val num = tx.installmentNumber
        val total = tx.totalInstallments
        if (num == null || total == null || total <= 1) return base
        val suffix = "$num/$total"
        return if (base.contains(suffix)) base else "$base ($suffix)"
    }

    private fun classifyKind(
        tx: OpenFinanceTransaction,
        isCreditAccount: Boolean,
    ): StatementRowKind =
        when (tx.direction) {
            OpenFinanceDirection.DEBIT -> StatementRowKind.EXPENSE
            OpenFinanceDirection.CREDIT ->
                if (isCreditAccount || isRefundSignal(tx.description)) {
                    StatementRowKind.REFUND
                } else {
                    StatementRowKind.INCOME
                }
        }

    internal fun isInvoicePaymentNoise(
        tx: OpenFinanceTransaction,
        isCreditAccount: Boolean,
        hasConnectedCreditCard: Boolean,
    ): Boolean {
        val normalized = normalizeTransactionText(tx.description)
        if (isCreditAccount && tx.direction == OpenFinanceDirection.CREDIT) {
            return CREDIT_INVOICE_PAYMENT_SIGNALS.any { normalized.contains(it) }
        }
        if (!isCreditAccount && hasConnectedCreditCard && tx.direction == OpenFinanceDirection.DEBIT) {
            return BANK_INVOICE_PAYMENT_SIGNALS.any { normalized.contains(it) }
        }
        return false
    }

    private fun isExplicitInternalTransferSignal(description: String): Boolean {
        val normalized = normalizeTransactionText(description)
        return INTERNAL_TRANSFER_SIGNALS.any { normalized.contains(it) }
    }

    private fun isHeuristicDuplicate(
        tx: OpenFinanceTransaction,
        description: String,
        kind: StatementRowKind,
        existingExpenses: List<Expense>,
        existingIncomes: List<IncomeEntry>,
    ): Boolean {
        val normalizedDesc = normalizeTransactionText(description)
        val descTokens = meaningfulTokens(description)
        val txMonth = YearMonth.fromDate(tx.date)
        return when (kind) {
            StatementRowKind.EXPENSE ->
                existingExpenses.any { existing ->
                    val existingDesc = normalizeTransactionText(existing.displayDescription().orEmpty())
                    val sameExactAmount = existing.amountCents == tx.amountCents
                    val gap = daysApart(existing.occurredAt, tx.date)
                    val sameDayOrMatchingDesc =
                        sameExactAmount &&
                            (
                                gap <= 1 ||
                                    (
                                        gap <= CARD_POSTING_DEDUP_WINDOW_DAYS &&
                                            (
                                                existingDesc == normalizedDesc ||
                                                    meaningfulTokens(existingDesc).any { it in descTokens }
                                            )
                                    )
                            )
                    val recurringSameMonthMatch =
                        existing.recurrenceType == RecurrenceType.MONTHLY &&
                            YearMonth.fromDate(existing.occurredAt) == txMonth &&
                            sameExactAmount &&
                            (existingDesc == normalizedDesc || meaningfulTokens(existingDesc).any { it in descTokens })
                    sameDayOrMatchingDesc || recurringSameMonthMatch
                }
            StatementRowKind.INCOME, StatementRowKind.REFUND ->
                existingIncomes.any { existing ->
                    existing.amountCents == tx.amountCents &&
                        daysApart(existing.receivedAt, tx.date) <= CARD_POSTING_DEDUP_WINDOW_DAYS
                }
        }
    }

    internal fun matchProviderCategory(
        providerCategory: String?,
        categories: List<Category>,
    ): String? {
        val raw = providerCategory?.trim()?.takeIf(String::isNotBlank) ?: return null
        val normalizedProvider = normalizeTransactionText(raw)
        categories.firstOrNull { cat ->
            val normalizedCat = normalizeTransactionText(cat.name)
            normalizedCat == normalizedProvider ||
                normalizedProvider.contains(normalizedCat) ||
                normalizedCat.contains(normalizedProvider)
        }?.let { return it.id }

        val targetKeywords =
            PROVIDER_CATEGORY_SYNONYMS.entries
                .firstOrNull { (key, _) -> normalizedProvider.contains(key) }
                ?.value
                ?: return null

        return categories.firstOrNull { cat ->
            val normalizedCat = normalizeTransactionText(cat.name)
            targetKeywords.any { keyword -> normalizedCat.contains(keyword) }
        }?.id
    }

    private fun meaningfulTokens(raw: String): Set<String> =
        normalizeTransactionText(raw)
            .split(' ', '-', '/', '*', '.')
            .map(String::trim)
            .filter { it.length >= 3 && it !in STOP_TOKENS }
            .toSet()

    private fun daysApart(
        a: LocalDate,
        b: LocalDate,
    ): Int = abs((a.toEpochDays() - b.toEpochDays()).toInt())

    private const val INTERNAL_TRANSFER_WINDOW_DAYS = 2
    private const val CARD_POSTING_DEDUP_WINDOW_DAYS = 3
    private const val SCHEDULE_AMOUNT_TOLERANCE_CENTS = 200L

    private val STOP_TOKENS = setOf("pix", "compra", "pagamento", "pagto", "debito", "credito", "ltda", "eireli", "com")

    private val INTERNAL_TRANSFER_SIGNALS =
        listOf(
            "transferencia entre contas",
            "mesma titularidade",
            "aplicacao automatica",
            "resgate automatico",
        )

    private val CREDIT_INVOICE_PAYMENT_SIGNALS =
        listOf(
            "pagamento recebido",
            "pagamento de fatura",
            "pagamento fatura",
            "pagamento efetuado",
            "pagto fatura",
            "credit card payment",
            "payment received",
        )

    private val STRUCTURED_INSTALLMENT_REGEX = Regex("(?:\\((\\d{1,2})/(\\d{1,2})\\)|\\b(\\d{1,2})/(\\d{1,2})\\b)")

    private val BANK_INVOICE_PAYMENT_SIGNALS =
        listOf(
            "pagamento de fatura",
            "pagamento fatura",
            "pagto fatura",
            "fatura cartao",
            "fatura do cartao",
            "pagamento cartao",
            "pagamento cartoes",
            "pagto cartao",
            "pgto cartao",
            "pag cartao",
            "boleto cartao",
            "boleto cartoes",
            "cartoes caixa",
            "fatura nubank",
            "fatura itau",
            "fatura inter",
            "fatura mercado pago",
            "fatura c6",
            "fatura bradesco",
            "fatura santander",
            "fatura caixa",
            "credit card payment",
        )

    private val PROVIDER_CATEGORY_SYNONYMS =
        mapOf(
            "groceries" to listOf("mercado", "supermercado", "alimentacao", "grocery"),
            "supermarket" to listOf("mercado", "supermercado", "alimentacao", "grocery"),
            "eating out" to listOf("lanche", "restaurante", "delivery", "alimentacao", "food"),
            "food delivery" to listOf("delivery", "lanche", "restaurante", "alimentacao"),
            "restaurant" to listOf("restaurante", "lanche", "alimentacao", "food"),
            "pharmacy" to listOf("saude", "farmacia", "health"),
            "healthcare" to listOf("saude", "medico", "health"),
            "health" to listOf("saude", "health"),
            "housing" to listOf("moradia", "casa", "aluguel", "housing"),
            "utilities" to listOf("moradia", "contas", "casa", "utilities"),
            "telecommunications" to listOf("internet", "celular", "moradia", "telecom"),
            "internet" to listOf("internet", "moradia"),
            "transportation" to listOf("carro", "transporte", "uber", "combustivel", "transport"),
            "automotive" to listOf("carro", "transporte", "combustivel", "auto"),
            "gas" to listOf("carro", "combustivel", "transporte"),
            "entertainment" to listOf("lazer", "entretenimento", "entertainment"),
            "shopping" to listOf("vestuario", "compras", "shopping"),
            "clothing" to listOf("vestuario", "roupa", "shopping"),
            "digital services" to listOf("assinatura", "tecnologia", "produtividade", "digital"),
            "software" to listOf("tecnologia", "produtividade", "assinatura"),
            "pets" to listOf("pet", "veterinario"),
            "investments" to listOf("investimento", "reserva", "investment"),
            "education" to listOf("educacao", "curso", "education"),
        )
}

/**
 * Exact decimal string (e.g. `"-45.9"`, `"1200.50"`, `"100"`) to signed [Long] cents without
 * ever using floating-point arithmetic.
 */
internal fun parseExactJsonDecimalToCents(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val negative = trimmed.startsWith('-')
    val unsigned = trimmed.trimStart('+', '-')
    if (unsigned.isEmpty()) return null
    val dotIndex = unsigned.indexOf('.')
    val wholeStr = if (dotIndex >= 0) unsigned.substring(0, dotIndex) else unsigned
    val fracStr = if (dotIndex >= 0) unsigned.substring(dotIndex + 1) else ""
    if (wholeStr.isEmpty() || !wholeStr.all(Char::isDigit) || !fracStr.all(Char::isDigit)) return null
    val whole = wholeStr.toLongOrNull() ?: return null
    val paddedFrac = fracStr.padEnd(2, '0')
    val baseFrac = paddedFrac.take(2).toLongOrNull() ?: return null
    val roundUp = if (fracStr.length > 2 && fracStr[2] >= '5') 1L else 0L
    val cents = whole * 100L + baseFrac + roundUp
    return if (negative) -cents else cents
}

/** Parses one-per-line or comma/semicolon-separated Pluggy Item IDs cleanly. */
fun parseOpenFinanceItemIds(raw: String): List<String> =
    raw
        .split('\n', '\r', ',', ';', ' ')
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinct()
