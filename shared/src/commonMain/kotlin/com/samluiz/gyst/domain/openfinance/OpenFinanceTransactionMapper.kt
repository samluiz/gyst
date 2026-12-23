package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.importer.MerchantCategoryMatcher
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.importer.inferStatementPaymentMethod
import com.samluiz.gyst.domain.importer.isRefundSignal
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.MerchantRule
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.usecase.DetectedOpenFinanceInstallment
import com.samluiz.gyst.domain.usecase.monthBounds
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
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
        creditBills: List<OpenFinanceCreditBill> = emptyList(),
        alreadyImportedTargetIds: Set<String> = emptySet(),
        existingInstallments: List<InstallmentPlan> = emptyList(),
        existingPlanMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
        merchantRules: List<MerchantRule> = emptyList(),
    ): List<OpenFinanceReviewItem> {
        val matcher = MerchantCategoryMatcher(existingExpenses, categories)
        val fallbackCategoryId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)
        val seenExternalIds = alreadyImportedExternalIds.toMutableSet()
        val creditBillsByAccount = creditBills.groupBy { it.accountId }
        val forecastOffsetByAccount =
            calibrateForecastOffsetsByAccount(transactions, creditBillsByAccount)
        val connectedAccounts = accountsById.values.toList()
        val manualExpensesForDedup =
            if (alreadyImportedTargetIds.isEmpty()) existingExpenses else existingExpenses.filterNot { it.id in alreadyImportedTargetIds }
        val manualIncomesForDedup =
            if (alreadyImportedTargetIds.isEmpty()) existingIncomes else existingIncomes.filterNot { it.id in alreadyImportedTargetIds }

        // Filter eligible transactions:
        // - BANK: only settled (non-PENDING) transactions up to `today` (never future scheduled debits).
        // - CREDIT: all POSTED transactions (up to `today` or linked to a bill) PLUS open-bill PENDING
        //   purchases up to the card's current open bill closing date (excluding future-month PENDING
        //   installments, which stay strictly in `detectStructuredInstallments` for 12M forecasting).
        val eligible =
            transactions
                .filter { tx ->
                    isEligibleForLedger(
                        tx = tx,
                        account = accountsById[tx.accountId],
                        accountBills = creditBillsByAccount[tx.accountId].orEmpty(),
                        today = today,
                        forecastToDueMonthOffset = forecastOffsetByAccount[tx.accountId] ?: 0,
                    )
                }
                .sortedByDescending { it.date }

        val internalTransferIds = detectInternalTransferExternalIds(eligible, connectedAccounts)
        val remainingDueSchedules =
            dueScheduleItems
                .filter { it.status == ScheduleStatus.DUE }
                .toMutableList()

        val initialItems =
            eligible.mapNotNull { tx ->
                if (!seenExternalIds.add(tx.externalId)) return@mapNotNull null

                val account = accountsById[tx.accountId]
                val isCreditAccount = tx.accountType == OpenFinanceAccountType.CREDIT
                val accountBills = creditBillsByAccount[tx.accountId].orEmpty()
                val effectiveDate =
                    if (isCreditAccount) {
                        resolveCreditCardBillDueDate(
                            tx = tx,
                            account = account,
                            accountBills = accountBills,
                            forecastToDueMonthOffset = forecastOffsetByAccount[tx.accountId] ?: 0,
                        )
                    } else {
                        tx.date
                    }
                val originalPurchaseDate = if (isCreditAccount) tx.purchaseDate ?: tx.date else tx.purchaseDate
                val effectiveTx =
                    tx.copy(
                        date = effectiveDate,
                        purchaseDate = originalPurchaseDate,
                    )

                val rawDisplayDescription = formatDisplayDescription(effectiveTx)
                val matchedRule =
                    if (merchantRules.isNotEmpty()) {
                        MerchantRuleEngine.applyRulesToCandidates(
                            candidates =
                                listOf(
                                    effectiveTx.descriptionRaw,
                                    effectiveTx.description,
                                    rawDisplayDescription,
                                    effectiveTx.merchantName,
                                    effectiveTx.merchantBusinessName,
                                    effectiveTx.counterpartyName,
                                ),
                            rules = merchantRules,
                        )
                    } else {
                        null
                    }
                val kind = classifyKind(effectiveTx, isCreditAccount)
                val matchedInstallmentPlan =
                    if (kind == StatementRowKind.EXPENSE && isCreditAccount && existingInstallments.isNotEmpty()) {
                        matchExistingInstallmentPlan(
                            tx = effectiveTx,
                            account = account,
                            existingPlans = existingInstallments,
                            existingPlanMetadata = existingPlanMetadata,
                            cycleConfig = cycleConfig,
                        )
                    } else {
                        null
                    }
                val baseDisplayDescription =
                    if (matchedInstallmentPlan != null) {
                        formatInstallmentExpenseTitle(matchedInstallmentPlan.name, effectiveTx)
                    } else {
                        rawDisplayDescription
                    }
                val displayDescription =
                    matchedRule?.customLabel
                        ?.trim()
                        ?.takeIf(String::isNotBlank)
                        ?: baseDisplayDescription
                val ignoredByRule = matchedRule?.ignoreTransaction == true
                val invoiceNoise = isInvoicePaymentNoise(effectiveTx, isCreditAccount, hasConnectedCreditCard)
                val internalTransfer =
                    isInternalBankTransfer(
                        tx = effectiveTx,
                        displayDescription = rawDisplayDescription,
                        pairedInternalIds = internalTransferIds,
                        connectedAccounts = connectedAccounts,
                        existingExpenses = existingExpenses,
                        existingIncomes = existingIncomes,
                    )
                val duplicate =
                    isHeuristicDuplicate(
                        tx = effectiveTx,
                        originalPurchaseDate = originalPurchaseDate,
                        description = displayDescription,
                        kind = kind,
                        existingExpenses = manualExpensesForDedup,
                        existingIncomes = manualIncomesForDedup,
                    )
                val paymentMethod =
                    if (isCreditAccount) {
                        PaymentMethod.CREDIT
                    } else {
                        inferStatementPaymentMethod(rawDisplayDescription, isCreditCard = false)
                    }

                val matchedSchedule =
                    if (kind == StatementRowKind.EXPENSE && !duplicate && !invoiceNoise && !internalTransfer && !ignoredByRule) {
                        claimMatchingScheduleItem(
                            tx = effectiveTx,
                            displayDescription = rawDisplayDescription,
                            remainingDueSchedules = remainingDueSchedules,
                            commitmentNamesByRefId = commitmentNamesByRefId,
                            cycleConfig = cycleConfig,
                            preferredRefId = matchedInstallmentPlan?.id,
                        )
                    } else {
                        null
                    }

                val ruleCategoryId =
                    matchedRule?.categoryId?.takeIf { ruleCat ->
                        ruleCat.isNotBlank() && (categories.isEmpty() || categories.any { it.id == ruleCat })
                    }
                val categoryId =
                    if (kind == StatementRowKind.EXPENSE) {
                        if (ruleCategoryId != null) {
                            ruleCategoryId
                        } else {
                            val learnedCategoryId = matcher.matchLearnedCategoryId(description = rawDisplayDescription)
                            val resolvedCategoryId =
                                BrazilianMerchantBrain.resolveBestCategoryId(
                                    description = "${effectiveTx.descriptionRaw ?: effectiveTx.description} $rawDisplayDescription",
                                    merchantName = effectiveTx.merchantName,
                                    businessName = effectiveTx.merchantBusinessName,
                                    counterpartyName = effectiveTx.counterpartyName,
                                    cnae = effectiveTx.merchantCnae,
                                    providerCategory = effectiveTx.providerCategory,
                                    categories = categories,
                                    payeeMcc = effectiveTx.payeeMcc,
                                )
                            matchedInstallmentPlan?.categoryId
                                ?: matchedSchedule?.categoryId
                                ?: resolvedCategoryId?.takeUnless { it == fallbackCategoryId && learnedCategoryId != null }
                                ?: learnedCategoryId
                                ?: matcher.matchCategoryId(description = rawDisplayDescription)
                                ?: fallbackCategoryId
                        }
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
                    transaction = effectiveTx.copy(description = displayDescription),
                    selected = !duplicate && !invoiceNoise && !internalTransfer && !ignoredByRule,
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
        return enrichFallbackCategoriesFromBatch(initialItems, categories, fallbackCategoryId)
    }

    /**
     * Propagates high-confidence categories (e.g. learned from a Pix payment carrying an official
     * IBGE CNAE) to fallback (`Outros`) transactions from the same merchant in the same sync batch
     * (e.g. credit card purchases where the bank omitted CNAE metadata).
     */
    private fun enrichFallbackCategoriesFromBatch(
        items: List<OpenFinanceReviewItem>,
        categories: List<Category>,
        fallbackCategoryId: String?,
    ): List<OpenFinanceReviewItem> {
        if (fallbackCategoryId == null || items.isEmpty()) return items
        val classifiedBatchExpenses =
            items.mapNotNull { item ->
                val catId = item.categoryId
                if (item.kind != StatementRowKind.EXPENSE || catId == null || catId == fallbackCategoryId) {
                    null
                } else {
                    Expense(
                        id = item.transaction.externalId,
                        occurredAt = item.transaction.date,
                        amountCents = item.transaction.amountCents,
                        categoryId = catId,
                        note = item.transaction.description,
                        merchant = item.transaction.description,
                        paymentMethod = item.paymentMethod,
                        recurrenceType = RecurrenceType.ONE_TIME,
                        createdAt = kotlin.time.Instant.fromEpochMilliseconds(0L),
                    )
                }
            }
        if (classifiedBatchExpenses.isEmpty()) return items
        val batchMatcher = MerchantCategoryMatcher(classifiedBatchExpenses, categories)
        return items.map { item ->
            if (item.kind == StatementRowKind.EXPENSE &&
                item.categoryId == fallbackCategoryId &&
                item.matchedScheduleItemId == null
            ) {
                val rescued = batchMatcher.matchLearnedCategoryId(item.transaction.description)
                if (rescued != null && rescued != fallbackCategoryId) {
                    item.copy(categoryId = rescued)
                } else {
                    item
                }
            } else {
                item
            }
        }
    }

    /**
     * Resolves whether an Open Finance transaction belongs in the posted/open-bill ledger.
     * - `BANK`: settled (`!PENDING`) and `date <= today`.
     * - `CREDIT`: `POSTED` (`date <= today` or attached to a bill) OR `PENDING` inside the current
     *   open billing cycle (`date <= currentOpenBillClosingDate`). Future-month `PENDING`
     *   installments (`date > currentOpenBillClosingDate`) are excluded from expenses and handled
     *   strictly by [detectStructuredInstallments].
     */
    internal fun calibrateForecastOffsetsByAccount(
        transactions: List<OpenFinanceTransaction>,
        creditBillsByAccount: Map<String, List<OpenFinanceCreditBill>>,
    ): Map<String, Int> =
        transactions
            .asSequence()
            .filter { it.accountType == OpenFinanceAccountType.CREDIT && it.billForecastMonth != null && !it.billId.isNullOrBlank() }
            .groupBy { it.accountId }
            .mapValues { (accountId, txs) ->
                val billsById = creditBillsByAccount[accountId].orEmpty().associateBy { it.id }
                val offsets =
                    txs.mapNotNull { tx ->
                        val fc = tx.billForecastMonth ?: return@mapNotNull null
                        val bill = tx.billId?.let { billsById[it] } ?: return@mapNotNull null
                        val dueYm = YearMonth.fromDate(bill.dueDate)
                        val delta = (dueYm.year * 12 + dueYm.month) - (fc.year * 12 + fc.month)
                        delta.takeIf { it in 0..1 }
                    }
                if (offsets.isEmpty()) {
                    0
                } else {
                    val counts = offsets.groupingBy { it }.eachCount()
                    if ((counts[1] ?: 0) > (counts[0] ?: 0)) 1 else 0
                }
            }

    internal fun isEligibleForLedger(
        tx: OpenFinanceTransaction,
        account: OpenFinanceAccount?,
        accountBills: List<OpenFinanceCreditBill>,
        today: LocalDate?,
        forecastToDueMonthOffset: Int = 0,
    ): Boolean {
        if (tx.amountCents <= 0L) return false
        val isPending = tx.status.equals("PENDING", ignoreCase = true)
        if (tx.accountType == OpenFinanceAccountType.CREDIT) {
            if (!isPending) {
                return today == null || tx.date <= today || tx.billId != null
            }
            if (today == null) return false
            val openClose = currentOpenBillClosingDate(account, accountBills, today)
            val latestBill = accountBills.maxByOrNull { it.dueDate }
            if (tx.billForecastMonth != null) {
                val txDueMonth = tx.billForecastMonth.plusMonths(forecastToDueMonthOffset)
                val latestBillNextDueMonth = latestBill?.let { YearMonth.fromDate(it.dueDate).plusMonths(1) }
                // Derive the currently open statement's due month from `today` and the card's
                // closing/due schedule so banks whose `/bills` list lags by a month (e.g. Mercado
                // Pago still listing Nov while Dec closed and Jan is open) never drop open-bill
                // PENDING purchases.
                val openCycleDueMonth =
                    openClose?.let { closeDate ->
                        val dueDay = latestBill?.dueDate?.day ?: account?.creditDueDay
                        if (dueDay != null && dueDay > closeDate.day) {
                            YearMonth.fromDate(closeDate)
                        } else {
                            YearMonth.fromDate(closeDate).plusMonths(1)
                        }
                    }
                val maxOpenBillDueMonth = listOfNotNull(latestBillNextDueMonth, openCycleDueMonth).maxOrNull()
                if (maxOpenBillDueMonth != null && txDueMonth > maxOpenBillDueMonth) return false
            }
            return if (openClose != null) tx.date <= openClose else tx.date <= today
        }
        return !isPending && (today == null || tx.date <= today)
    }

    /**
     * Computes the closing date of the card's currently open statement as of [today], derived
     * strictly from Pluggy `/bills` (`billClosingDate`) or the account's closing day. Returns
     * `null` when Pluggy has not exposed any closing schedule for the card yet.
     */
    fun currentOpenBillClosingDate(
        account: OpenFinanceAccount?,
        accountBills: List<OpenFinanceCreditBill>,
        today: LocalDate,
    ): LocalDate? {
        val latestBill = accountBills.maxByOrNull { it.dueDate }
        val closingDay = latestBill?.closingDate?.day ?: account?.creditClosingDay ?: return null
        val todayMonth = YearMonth.fromDate(today)
        val thisMonthClose = dateForMonthDay(todayMonth, closingDay)
        var openCloseMonth = if (today <= thisMonthClose) todayMonth else todayMonth.plusMonths(1)
        val latestClosedDate = latestBill?.closingDate
        if (latestClosedDate != null && dateForMonthDay(openCloseMonth, closingDay) <= latestClosedDate) {
            openCloseMonth = openCloseMonth.plusMonths(1)
        }
        return dateForMonthDay(openCloseMonth, closingDay)
    }

    /**
     * Resolves the statement due date (`billDueDate`) for a credit card transaction so expenses
     * and card refunds are accounted in the financial cycle when the bill is actually paid (rule 1A).
     * Priority:
     * 1. Exact Pluggy `/bills` match via `creditCardMetadata.billId`.
     * 2. Authoritative `creditCardMetadata.billForecastDate` (`YYYY-MM`) + per-account calibrated offset.
     * 3. Closing-day / due-day calculation fallback when neither structured field is present.
     */
    fun resolveCreditCardBillDueDate(
        tx: OpenFinanceTransaction,
        account: OpenFinanceAccount?,
        accountBills: List<OpenFinanceCreditBill>,
        forecastToDueMonthOffset: Int = 0,
    ): LocalDate {
        if (tx.accountType != OpenFinanceAccountType.CREDIT) return tx.date
        if (!tx.billId.isNullOrBlank()) {
            accountBills.firstOrNull { it.id == tx.billId }?.let { return it.dueDate }
        }
        val latestBill = accountBills.maxByOrNull { it.dueDate }
        val closingDay = latestBill?.closingDate?.day ?: account?.creditClosingDay
        val dueDay = latestBill?.dueDate?.day ?: account?.creditDueDay
        if (tx.billForecastMonth != null) {
            val dueMonth = tx.billForecastMonth.plusMonths(forecastToDueMonthOffset)
            return dateForMonthDay(dueMonth, dueDay ?: DEFAULT_UNSCHEDULED_BILL_DUE_DAY)
        }
        if (closingDay == null || dueDay == null) return tx.date

        val txMonth = YearMonth.fromDate(tx.date)
        val thisMonthClosing = dateForMonthDay(txMonth, closingDay)
        var closingMonth = if (tx.date <= thisMonthClosing) txMonth else txMonth.plusMonths(1)

        // When a transaction has no billId, it was NOT part of the latest closed bill: if its
        // nominal closing date is <= latestBill.closingDate (e.g. a late-settling purchase or
        // installment posted on closing day), it rolls forward into the next open statement.
        val latestClosedDate = latestBill?.closingDate
        if (tx.billId.isNullOrBlank() &&
            latestClosedDate != null &&
            dateForMonthDay(closingMonth, closingDay) <= latestClosedDate
        ) {
            closingMonth = closingMonth.plusMonths(1)
        }

        val dueMonth = if (dueDay > closingDay) closingMonth else closingMonth.plusMonths(1)
        return dateForMonthDay(dueMonth, dueDay)
    }

    /**
     * Builds a canonical structured installment identity key derived strictly from Pluggy metadata
     * (`cardScope`, `purchaseDate`, `totalInstallments`, `feeType`) so all installments of the same
     * purchase or annual fee unify cleanly regardless of bank description truncation or glued text.
     */
    fun buildInstallmentGroupKey(
        cardScope: String?,
        purchaseDate: LocalDate?,
        totalInstallments: Int?,
        feeType: String? = null,
        startYearMonth: YearMonth? = null,
    ): String? {
        val total = totalInstallments?.takeIf { it in 2..48 } ?: return null
        val scope = cardScope?.trim()?.takeIf(String::isNotBlank) ?: return null
        if (feeType.equals("ANNUAL_FEE", ignoreCase = true)) {
            val anchor = startYearMonth?.toString() ?: return null
            return "fee:$scope|ANNUAL_FEE|$total|$anchor"
        }
        val pDate = purchaseDate ?: return null
        return "inst:$scope|$pDate|$total"
    }

    /**
     * Strips embedded installment suffixes from bank descriptions for clean display titles and
     * legacy fallback matching, including glued fixed-width bank tails like `Diferenci01/12` or
     * `Magazine Luiza 134802/21` whenever [installmentNumber] and [totalInstallments] confirm them.
     */
    fun stripEmbeddedInstallmentSuffix(
        raw: String,
        installmentNumber: Int? = null,
        totalInstallments: Int? = null,
    ): String {
        var working =
            raw
                .replace(STRUCTURED_INSTALLMENT_REGEX, "")
                .replace(INSTALLMENT_DE_REGEX, "")
                .trim()
        if (totalInstallments != null && totalInstallments in 2..48) {
            val totalStr = totalInstallments.toString()
            val totalPad = totalStr.padStart(2, '0')
            if (installmentNumber != null && installmentNumber in 1..totalInstallments) {
                val numStr = installmentNumber.toString()
                val numPad = numStr.padStart(2, '0')
                val exactGlued =
                    Regex(
                        "(?:$numPad/$totalPad|$numStr/$totalStr)\\s*$",
                        RegexOption.IGNORE_CASE,
                    )
                working = working.replace(exactGlued, "")
            } else {
                val genericGlued =
                    Regex(
                        "(?:\\d{2}/$totalPad|\\d{1,2}/$totalStr)\\s*$",
                        RegexOption.IGNORE_CASE,
                    )
                working = working.replace(genericGlued, "")
            }
        }
        return working
            .replace(Regex("\\s{2,}"), " ")
            .trim(' ', '-', '/', '(', ')')
    }

    internal fun dateForMonthDay(
        ym: YearMonth,
        day: Int,
    ): LocalDate {
        val lastDay = monthBounds(ym).second.day
        return LocalDate(ym.year, ym.month, day.coerceIn(1, lastDay))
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
        categories: List<Category> = emptyList(),
        creditBills: List<OpenFinanceCreditBill> = emptyList(),
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
        existingPlanMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
    ): List<DetectedOpenFinanceInstallment> {
        val fallbackCat = fallbackCategoryId ?: return emptyList()
        val creditBillsByAccount = creditBills.groupBy { it.accountId }
        val forecastOffsetByAccount =
            calibrateForecastOffsetsByAccount(transactions, creditBillsByAccount)
        val existingTracked =
            existingPlans
                .filter { it.active }
                .map { plan ->
                    val pMeta = existingPlanMetadata["${OpenFinanceEntityKind.INSTALLMENT.name}:${plan.id}"]
                    val cleanPlanName =
                        stripEmbeddedInstallmentSuffix(
                            raw = plan.name,
                            installmentNumber = pMeta?.installmentNumber,
                            totalInstallments = plan.totalInstallments,
                        )
                    Triple(plan, pMeta, normalizeTransactionText(cleanPlanName))
                }
        val candidates = mutableListOf<DetectedOpenFinanceInstallment>()

        // Prefer later installments (num > 1) first so the representative monthlyAmountCents uses
        // the standard recurring installment value rather than installment 1/N's centavo rounding.
        transactions
            .filter {
                it.accountType == OpenFinanceAccountType.CREDIT &&
                    it.direction == OpenFinanceDirection.DEBIT &&
                    it.amountCents > 0L
            }
            .sortedWith(
                compareByDescending<OpenFinanceTransaction> { it.installmentNumber ?: 0 }
                    .thenByDescending { it.date },
            )
            .forEach { tx ->
                val rawDesc = formatDisplayDescription(tx)
                val parsedPair =
                    if (tx.installmentNumber != null && tx.totalInstallments != null) {
                        tx.installmentNumber to tx.totalInstallments
                    } else {
                        parseInstallmentFraction(tx.descriptionRaw ?: rawDesc)
                            ?: parseInstallmentFraction(rawDesc)
                            ?: return@forEach
                    }
                val num = parsedPair.first
                val total = parsedPair.second
                if (total < 2 || total > 48 || num < 1 || num >= total) return@forEach

                val cleanName =
                    stripEmbeddedInstallmentSuffix(
                        raw = rawDesc,
                        installmentNumber = num,
                        totalInstallments = total,
                    ).ifBlank { tx.description }
                val normName = normalizeTransactionText(cleanName)
                val account = accountsById[tx.accountId]
                val billDueDate =
                    resolveCreditCardBillDueDate(
                        tx = tx,
                        account = account,
                        accountBills = creditBillsByAccount[tx.accountId].orEmpty(),
                        forecastToDueMonthOffset = forecastOffsetByAccount[tx.accountId] ?: 0,
                    )
                val txMonth = FinancialCycle.cycleMonthForDate(billDueDate, cycleConfig)
                val startMonth = txMonth.plusMonths(-(num - 1))
                val endMonth = startMonth.plusMonths(total - 1)
                if (endMonth < currentMonth) return@forEach

                val cardId = account?.mappedCreditCardId
                val groupKey =
                    buildInstallmentGroupKey(
                        cardScope = cardId ?: tx.accountId,
                        purchaseDate = tx.purchaseDate,
                        totalInstallments = total,
                        feeType = tx.feeType,
                        startYearMonth = startMonth,
                    )
                val amountTol = maxOf(SCHEDULE_AMOUNT_TOLERANCE_CENTS, (tx.amountCents * 2L) / 100L)
                val alreadyTracked =
                    existingTracked.any { (existingPlan, existingMeta, existingName) ->
                        if (abs(existingPlan.monthlyAmountCents - tx.amountCents) > amountTol) return@any false
                        val structuredMatch =
                            !groupKey.isNullOrBlank() && groupKey == existingMeta?.installmentGroupKey
                        val purchaseDateMatch =
                            tx.purchaseDate != null &&
                                tx.purchaseDate == existingMeta?.purchaseDate &&
                                existingPlan.totalInstallments == total &&
                                !tx.feeType.equals("ANNUAL_FEE", ignoreCase = true)
                        val annualFeeMatch =
                            tx.feeType.equals("ANNUAL_FEE", ignoreCase = true) &&
                                existingMeta?.feeType.equals("ANNUAL_FEE", ignoreCase = true) &&
                                existingPlan.totalInstallments == total &&
                                abs(
                                    (existingPlan.startYearMonth.year * 12 + existingPlan.startYearMonth.month) -
                                        (startMonth.year * 12 + startMonth.month),
                                ) <= 1
                        val nameMatch =
                            existingName == normName ||
                                (
                                    existingName.length >= 4 &&
                                        normName.length >= 4 &&
                                        (existingName.contains(normName) || normName.contains(existingName))
                                )
                        val metaTextMatch =
                            listOfNotNull(existingMeta?.descriptionRaw, existingMeta?.merchantName)
                                .map { raw ->
                                    normalizeTransactionText(
                                        stripEmbeddedInstallmentSuffix(
                                            raw = raw,
                                            installmentNumber = existingMeta?.installmentNumber,
                                            totalInstallments = existingPlan.totalInstallments,
                                        ),
                                    )
                                }
                                .any { metaNorm ->
                                    metaNorm.length >= 4 &&
                                        normName.length >= 4 &&
                                        (metaNorm == normName || metaNorm.contains(normName) || normName.contains(metaNorm))
                                }
                        structuredMatch || purchaseDateMatch || annualFeeMatch || nameMatch || metaTextMatch
                    }
                if (alreadyTracked) return@forEach

                val duplicateInBatch =
                    candidates.any { existing ->
                        if (existing.totalInstallments != total) return@any false
                        if (abs(existing.monthlyAmountCents - tx.amountCents) > amountTol) return@any false
                        if (!groupKey.isNullOrBlank() && groupKey == existing.installmentGroupKey) return@any true
                        val existingNormName = normalizeTransactionText(existing.name)
                        val nameOverlap =
                            existingNormName == normName ||
                                (
                                    existingNormName.length >= 4 &&
                                        normName.length >= 4 &&
                                        (existingNormName.contains(normName) || normName.contains(existingNormName))
                                )
                        val sameCard =
                            existing.creditCardId == null ||
                                cardId == null ||
                                existing.creditCardId == cardId
                        val startDelta =
                            abs(
                                (existing.startYearMonth.year * 12 + existing.startYearMonth.month) -
                                    (startMonth.year * 12 + startMonth.month),
                            )
                        nameOverlap && sameCard && startDelta <= 1
                    }
                if (duplicateInBatch) return@forEach

                val remaining =
                    ((endMonth.year - currentMonth.year) * 12 + (endMonth.month - currentMonth.month) + 1)
                        .coerceIn(1, total)
                val resolvedCategoryId =
                    BrazilianMerchantBrain.resolveBestCategoryId(
                        description = "${tx.descriptionRaw ?: tx.description} $cleanName",
                        merchantName = tx.merchantName,
                        businessName = tx.merchantBusinessName,
                        counterpartyName = tx.counterpartyName,
                        cnae = tx.merchantCnae,
                        providerCategory = tx.providerCategory,
                        categories = categories,
                        payeeMcc = tx.payeeMcc,
                    ) ?: fallbackCat
                val key = groupKey?.let { "$it|${tx.amountCents / 1000L}" } ?: "$normName|$total|${tx.amountCents}"
                candidates +=
                    DetectedOpenFinanceInstallment(
                        key = key,
                        name = cleanName,
                        monthlyAmountCents = tx.amountCents,
                        currentInstallment = num,
                        totalInstallments = total,
                        remainingInstallments = remaining,
                        startYearMonth = startMonth,
                        endYearMonth = endMonth,
                        categoryId = resolvedCategoryId,
                        creditCardId = cardId,
                        installmentGroupKey = groupKey,
                        sourceExternalId = tx.externalId,
                    )
            }
        return candidates
    }

    /**
     * Pairs outgoing `BANK` DEBITs with incoming `BANK` CREDITs across DIFFERENT connected accounts
     * with the exact same amount within ±2 days ONLY when both sides are genuine bank transfer
     * operations (PIX / TED / DOC / TRANSFER — never `OUTROS` card/merchant payments, `BOLETO`, or
     * `RESGATE_APLIC_FINANCEIRA`) AND, when connected owner metadata exists, at least one side
     * matches a connected account owner or `"Same person transfer"`.
     */
    internal fun detectInternalTransferExternalIds(
        transactions: List<OpenFinanceTransaction>,
        connectedAccounts: List<OpenFinanceAccount> = emptyList(),
    ): Set<String> {
        val hasOwnerMetadata =
            connectedAccounts.any { !it.ownerName.isNullOrBlank() || !it.ownerTaxNumber.isNullOrBlank() }
        val bankDebits =
            transactions.filter {
                it.accountType == OpenFinanceAccountType.BANK &&
                    it.direction == OpenFinanceDirection.DEBIT &&
                    isBankTransferOperation(it)
            }
        val bankCredits =
            transactions
                .filter {
                    it.accountType == OpenFinanceAccountType.BANK &&
                        it.direction == OpenFinanceDirection.CREDIT &&
                        isBankTransferOperation(it)
                }
                .toMutableList()
        val paired = mutableSetOf<String>()
        bankDebits.forEach { debit ->
            val debitIsOwner =
                isSamePersonProviderCategory(debit.providerCategory) ||
                    isConnectedOwnerTransfer(
                        description = "${debit.descriptionRaw ?: debit.description} ${debit.description}",
                        counterpartyName = debit.counterpartyName,
                        counterpartyDocument = debit.counterpartyDocument,
                        operationType = debit.operationType,
                        connectedAccounts = connectedAccounts,
                    )
            val matchIndex =
                bankCredits.indexOfFirst { credit ->
                    if (credit.accountId == debit.accountId ||
                        credit.amountCents != debit.amountCents ||
                        daysApart(credit.date, debit.date) > INTERNAL_TRANSFER_WINDOW_DAYS
                    ) {
                        return@indexOfFirst false
                    }
                    if (!hasOwnerMetadata) return@indexOfFirst true
                    if (debitIsOwner) return@indexOfFirst true
                    isSamePersonProviderCategory(credit.providerCategory) ||
                        isConnectedOwnerTransfer(
                            description = "${credit.descriptionRaw ?: credit.description} ${credit.description}",
                            counterpartyName = credit.counterpartyName,
                            counterpartyDocument = credit.counterpartyDocument,
                            operationType = credit.operationType,
                            connectedAccounts = connectedAccounts,
                        )
                }
            if (matchIndex >= 0) {
                val credit = bankCredits.removeAt(matchIndex)
                paired += debit.externalId
                paired += credit.externalId
            }
        }
        return paired
    }

    internal fun isBankTransferOperation(tx: OpenFinanceTransaction): Boolean {
        if (tx.accountType != OpenFinanceAccountType.BANK) return false
        val normOp = tx.operationType?.uppercase().orEmpty()
        if (normOp in NON_TRANSFER_BANK_OPERATION_TYPES) return false
        if (
            normOp.contains("PIX") ||
            normOp.contains("TED") ||
            normOp.contains("DOC") ||
            normOp.contains("TRANSFER")
        ) {
            return true
        }
        // Only fall back to description text when Pluggy did not supply an explicit non-transfer op type
        if (normOp.isNotBlank()) return false
        val normDesc = normalizeTransactionText("${tx.descriptionRaw ?: tx.description} ${tx.description}")
        return normDesc.contains("pix") ||
            normDesc.contains("transferencia") ||
            normDesc.contains("ted ") ||
            normDesc.contains("doc ")
    }

    private fun isSamePersonProviderCategory(providerCategory: String?): Boolean {
        val norm = normalizeTransactionText(providerCategory.orEmpty())
        return norm.contains("same person") || norm.contains("mesma titularidade")
    }

    internal fun isInternalBankTransfer(
        tx: OpenFinanceTransaction,
        displayDescription: String = formatDisplayDescription(tx),
        pairedInternalIds: Set<String> = emptySet(),
        connectedAccounts: List<OpenFinanceAccount> = emptyList(),
        existingExpenses: List<Expense> = emptyList(),
        existingIncomes: List<IncomeEntry> = emptyList(),
    ): Boolean {
        if (tx.externalId in pairedInternalIds) return true
        if (tx.accountType != OpenFinanceAccountType.BANK) return false
        if (tx.operationType.equals("TRANSFERENCIA_SALDO_RESERVADO", ignoreCase = true)) return true
        val fullDesc = "${tx.descriptionRaw ?: tx.description} $displayDescription"
        if (isExplicitInternalTransferSignal(fullDesc)) return true
        // Only apply connected-owner name/CPF matching to outgoing DEBITs.
        // Unpaired incoming CREDITs in the owner's own name (e.g. salary from an external PJ or
        // salary account not connected in Open Finance) must stay as real income.
        if (tx.direction == OpenFinanceDirection.DEBIT &&
            isConnectedOwnerTransfer(
                description = fullDesc,
                counterpartyName = tx.counterpartyName,
                counterpartyDocument = tx.counterpartyDocument,
                operationType = tx.operationType,
                connectedAccounts = connectedAccounts,
            )
        ) {
            return true
        }
        return matchesCrossSyncOppositeTransfer(tx, connectedAccounts, existingExpenses, existingIncomes)
    }

    internal fun isHistoricalNoiseExpense(
        expense: Expense,
        hasConnectedCreditCard: Boolean,
    ): Boolean {
        val desc = expense.displayDescription().orEmpty()
        if (desc.isBlank()) return false
        val normalized = normalizeTransactionText(desc)
        if (isExplicitInternalTransferSignal(desc)) return true
        if (expense.paymentMethod == PaymentMethod.CREDIT) {
            if (CREDIT_CARRYOVER_DEBIT_SIGNALS.any { normalized.contains(it) }) return true
        } else if (hasConnectedCreditCard) {
            if (BANK_INVOICE_PAYMENT_SIGNALS.any { normalized.contains(it) }) return true
        }
        return false
    }

    internal fun isHistoricalNoiseIncome(income: IncomeEntry): Boolean {
        val desc = income.description
        if (desc.isBlank()) return false
        val normalized = normalizeTransactionText(desc)
        if (isExplicitInternalTransferSignal(desc)) return true
        return CREDIT_INVOICE_PAYMENT_SIGNALS.any { normalized.contains(it) }
    }

    private fun claimMatchingScheduleItem(
        tx: OpenFinanceTransaction,
        displayDescription: String,
        remainingDueSchedules: MutableList<PaymentScheduleItem>,
        commitmentNamesByRefId: Map<String, String>,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
        preferredRefId: String? = null,
    ): PaymentScheduleItem? {
        val txCycleMonth = FinancialCycle.cycleMonthForDate(tx.date, cycleConfig)
        val sameMonthDue =
            remainingDueSchedules.filter { FinancialCycle.cycleMonthForDate(it.dueDate, cycleConfig) == txCycleMonth }
        if (sameMonthDue.isEmpty()) return null

        val byPreferredRef =
            preferredRefId?.let { refId ->
                sameMonthDue.firstOrNull { it.refId == refId }
            }
        val descTokens = meaningfulTokens(displayDescription)
        val byNameAndAmount =
            sameMonthDue.firstOrNull { schedule ->
                val name = commitmentNamesByRefId[schedule.refId].orEmpty()
                val nameTokens = meaningfulTokens(name)
                val nameOverlap = nameTokens.isNotEmpty() && nameTokens.any { it in descTokens }
                nameOverlap && abs(schedule.amountCents - tx.amountCents) <= SCHEDULE_AMOUNT_TOLERANCE_CENTS
            }
        val matched =
            byPreferredRef
                ?: byNameAndAmount
                ?: sameMonthDue.singleOrNull { schedule ->
                    schedule.amountCents == tx.amountCents
                }
        if (matched != null) {
            remainingDueSchedules.remove(matched)
        }
        return matched
    }

    /**
     * Matches an Open Finance credit-card debit [tx] (whose [OpenFinanceTransaction.date] is
     * already resolved to the bill due date) to an active [InstallmentPlan], preferring structured
     * Open Finance identity (`installmentGroupKey`, `purchaseDate`, `ANNUAL_FEE`) before falling
     * back to normalized/canonical text overlap against the plan's name or stored merchant metadata.
     */
    fun matchExistingInstallmentPlan(
        tx: OpenFinanceTransaction,
        account: OpenFinanceAccount?,
        existingPlans: List<InstallmentPlan>,
        existingPlanMetadata: Map<String, OpenFinanceEntityMetadata>,
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): InstallmentPlan? {
        if (tx.accountType != OpenFinanceAccountType.CREDIT ||
            tx.direction != OpenFinanceDirection.DEBIT ||
            tx.amountCents <= 0L
        ) {
            return null
        }
        val rawDesc = formatDisplayDescription(tx)
        val parsed =
            if (tx.installmentNumber != null && tx.totalInstallments != null) {
                tx.installmentNumber to tx.totalInstallments
            } else {
                parseInstallmentFraction(tx.descriptionRaw ?: rawDesc)
                    ?: parseInstallmentFraction(rawDesc)
            } ?: return null
        val (num, total) = parsed
        if (total < 2 || num < 1 || num > total) return null

        val txStartMonth = FinancialCycle.cycleMonthForDate(tx.date, cycleConfig).plusMonths(-(num - 1))
        val txGroupKey =
            buildInstallmentGroupKey(
                cardScope = account?.mappedCreditCardId ?: tx.accountId,
                purchaseDate = tx.purchaseDate,
                totalInstallments = total,
                feeType = tx.feeType,
                startYearMonth = txStartMonth,
            )
        val cleanTxDesc = stripEmbeddedInstallmentSuffix(rawDesc, num, total)
        val normTxDesc = normalizeTransactionText(cleanTxDesc)

        var fallbackMatch: InstallmentPlan? = null
        existingPlans.forEach { plan ->
            if (!plan.active || plan.totalInstallments != total) return@forEach
            val amountTol = maxOf(SCHEDULE_AMOUNT_TOLERANCE_CENTS, (plan.monthlyAmountCents * 2L) / 100L)
            if (abs(tx.amountCents - plan.monthlyAmountCents) > amountTol) return@forEach

            val planMeta =
                existingPlanMetadata["${OpenFinanceEntityKind.INSTALLMENT.name}:${plan.id}"]
                    ?: existingPlanMetadata[plan.id]
            val sameCard =
                plan.creditCardId.isNullOrBlank() ||
                    account?.mappedCreditCardId.isNullOrBlank() ||
                    plan.creditCardId == account?.mappedCreditCardId
            val startDelta =
                abs(
                    (plan.startYearMonth.year * 12 + plan.startYearMonth.month) -
                        (txStartMonth.year * 12 + txStartMonth.month),
                )

            val groupKeyMatch =
                !txGroupKey.isNullOrBlank() && txGroupKey == planMeta?.installmentGroupKey
            val purchaseDateMatch =
                sameCard &&
                    tx.purchaseDate != null &&
                    tx.purchaseDate == planMeta?.purchaseDate &&
                    !tx.feeType.equals("ANNUAL_FEE", ignoreCase = true)
            val annualFeeMatch =
                sameCard &&
                    tx.feeType.equals("ANNUAL_FEE", ignoreCase = true) &&
                    planMeta?.feeType.equals("ANNUAL_FEE", ignoreCase = true) &&
                    startDelta <= 1
            if (groupKeyMatch || purchaseDateMatch || annualFeeMatch) {
                return plan
            }

            if (fallbackMatch == null && sameCard && startDelta <= 1 && normTxDesc.length >= 4) {
                val candidateTexts =
                    listOfNotNull(
                        plan.name,
                        planMeta?.descriptionRaw,
                        planMeta?.merchantName,
                    )
                val textOverlap =
                    candidateTexts.any { candidate ->
                        val stripped =
                            stripEmbeddedInstallmentSuffix(
                                raw = candidate,
                                installmentNumber = planMeta?.installmentNumber,
                                totalInstallments = plan.totalInstallments,
                            )
                        val normCandidate = normalizeTransactionText(stripped)
                        normCandidate.length >= 4 &&
                            (
                                normCandidate == normTxDesc ||
                                    normCandidate.contains(normTxDesc) ||
                                    normTxDesc.contains(normCandidate)
                            )
                    }
                if (textOverlap) {
                    fallbackMatch = plan
                }
            }
        }
        return fallbackMatch
    }

    /**
     * Formats an imported installment expense title using the matched [InstallmentPlan.name]
     * while preserving the installment suffix (` (N/M)`) when present on [tx].
     */
    fun formatInstallmentExpenseTitle(
        planName: String,
        tx: OpenFinanceTransaction,
    ): String {
        val parsed =
            if (tx.installmentNumber != null && tx.totalInstallments != null) {
                tx.installmentNumber to tx.totalInstallments
            } else {
                parseInstallmentFraction(tx.descriptionRaw ?: tx.description)
                    ?: parseInstallmentFraction(tx.description)
            }
        val num = parsed?.first
        val total = parsed?.second
        val base = stripEmbeddedInstallmentSuffix(planName, num, total).ifBlank { planName.trim() }
        if (num == null || total == null || total <= 1) return base
        val suffix = "$num/$total"
        return if (base.contains(suffix)) base else "$base ($suffix)"
    }

    internal fun formatDisplayDescription(tx: OpenFinanceTransaction): String {
        val raw = tx.description.trim().ifBlank { tx.institutionName }
        val num = tx.installmentNumber
        val total = tx.totalInstallments
        val rawForClean =
            if (num != null && total != null && total > 1) {
                stripEmbeddedInstallmentSuffix(raw, num, total).ifBlank { raw }
            } else {
                raw
            }
        val base =
            MerchantCleaner.cleanDisplayTitle(
                rawDescription = rawForClean,
                merchantName = tx.merchantName,
                counterpartyName = tx.counterpartyName,
                isPixIncome = tx.direction == OpenFinanceDirection.CREDIT && tx.operationType.equals("PIX", ignoreCase = true),
                merchantBusinessName = tx.merchantBusinessName,
            ).ifBlank { rawForClean }
        if (num == null || total == null || total <= 1) return base
        val suffix = "$num/$total"
        return if (base.contains(suffix)) base else "$base ($suffix)"
    }

    /**
     * Dynamically detects transfers between connected accounts owned by the user or household
     * members whose accounts are connected in Open Finance (never hardcoded — strictly derived
     * from Pluggy account `ownerName` and `ownerTaxNumber`).
     */
    fun isConnectedOwnerTransfer(
        description: String,
        counterpartyName: String?,
        counterpartyDocument: String?,
        operationType: String?,
        connectedAccounts: List<OpenFinanceAccount>,
    ): Boolean {
        if (connectedAccounts.isEmpty()) return false
        val normDesc = normalizeTransactionText(description)
        val normOp = operationType?.uppercase().orEmpty()
        val isTransferLike =
            normOp.contains("PIX") ||
                normOp.contains("TED") ||
                normOp.contains("DOC") ||
                normOp.contains("TRANSFER") ||
                normDesc.contains("pix") ||
                normDesc.contains("transferencia") ||
                normDesc.contains("ted ") ||
                normDesc.contains("doc ")
        if (!isTransferLike) return false

        val cpDocDigits = counterpartyDocument?.filter(Char::isDigit).orEmpty()
        val cpNameNorm = normalizeTransactionText(counterpartyName.orEmpty())
        val searchText = "$normDesc $cpNameNorm"

        return connectedAccounts.any { acc ->
            val ownerDocDigits = acc.ownerTaxNumber?.filter(Char::isDigit).orEmpty()
            val docMatch =
                when {
                    cpDocDigits.length >= 11 && ownerDocDigits.length >= 11 -> cpDocDigits == ownerDocDigits
                    // Masked Brazilian CPF (e.g. ***.456.789-**) matches middle 6 digits of owner's 11-digit CPF
                    cpDocDigits.length == 6 && ownerDocDigits.length == 11 ->
                        ownerDocDigits.substring(3, 9) == cpDocDigits
                    else -> false
                }
            if (docMatch) return@any true

            val ownerTokens = meaningfulPersonNameTokens(acc.ownerName.orEmpty())
            if (ownerTokens.size < 2) return@any false
            val firstToken = ownerTokens.first()
            val textTokens = meaningfulPersonNameTokens(searchText).toSet()
            if (firstToken !in textTokens) return@any false
            val matchedCount = ownerTokens.count { token -> token in textTokens }
            matchedCount >= 2
        }
    }

    internal fun parseInstallmentFraction(raw: String): Pair<Int, Int>? {
        STRUCTURED_INSTALLMENT_REGEX.find(raw)?.let { m ->
            val n = (m.groupValues[1].ifBlank { m.groupValues[3] }).toIntOrNull()
            val t = (m.groupValues[2].ifBlank { m.groupValues[4] }).toIntOrNull()
            if (n != null && t != null) return n to t
        }
        INSTALLMENT_DE_REGEX.find(raw)?.let { m ->
            val n = m.groupValues[1].toIntOrNull()
            val t = m.groupValues[2].toIntOrNull()
            if (n != null && t != null) return n to t
        }
        return null
    }

    private fun matchesCrossSyncOppositeTransfer(
        tx: OpenFinanceTransaction,
        connectedAccounts: List<OpenFinanceAccount>,
        existingExpenses: List<Expense>,
        existingIncomes: List<IncomeEntry>,
    ): Boolean {
        if (!isBankTransferOperation(tx)) return false
        val hasOwnerMetadata =
            connectedAccounts.any { !it.ownerName.isNullOrBlank() || !it.ownerTaxNumber.isNullOrBlank() }
        if (hasOwnerMetadata) {
            val matchesOwner =
                isSamePersonProviderCategory(tx.providerCategory) ||
                    isConnectedOwnerTransfer(
                        description = "${tx.descriptionRaw ?: tx.description} ${tx.description}",
                        counterpartyName = tx.counterpartyName,
                        counterpartyDocument = tx.counterpartyDocument,
                        operationType = tx.operationType,
                        connectedAccounts = connectedAccounts,
                    )
            if (!matchesOwner) return false
        }
        return when (tx.direction) {
            OpenFinanceDirection.DEBIT ->
                existingIncomes.any { inc ->
                    inc.amountCents == tx.amountCents &&
                        daysApart(inc.receivedAt, tx.date) <= INTERNAL_TRANSFER_WINDOW_DAYS &&
                        (
                            normalizeTransactionText(inc.description).contains("pix") ||
                                normalizeTransactionText(inc.description).contains("transferencia")
                        )
                }
            OpenFinanceDirection.CREDIT ->
                existingExpenses.any { exp ->
                    exp.paymentMethod != PaymentMethod.CREDIT &&
                        exp.amountCents == tx.amountCents &&
                        daysApart(exp.occurredAt, tx.date) <= INTERNAL_TRANSFER_WINDOW_DAYS &&
                        (
                            exp.paymentMethod == PaymentMethod.PIX ||
                                exp.paymentMethod == PaymentMethod.TRANSFER ||
                                normalizeTransactionText(exp.displayDescription().orEmpty()).contains("pix")
                        )
                }
        }
    }

    private fun meaningfulPersonNameTokens(raw: String): List<String> =
        normalizeTransactionText(raw)
            .split(' ', '-', '/', '*', '.', '|')
            .map(String::trim)
            .filter { it.length >= 3 && it !in PERSON_NAME_CONNECTORS }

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
        val normalized = normalizeTransactionText("${tx.descriptionRaw ?: tx.description} ${tx.description}")
        if (isCreditAccount && tx.direction == OpenFinanceDirection.DEBIT) {
            return CREDIT_CARRYOVER_DEBIT_SIGNALS.any { normalized.contains(it) }
        }
        if (isCreditAccount && tx.direction == OpenFinanceDirection.CREDIT) {
            return CREDIT_INVOICE_PAYMENT_SIGNALS.any { normalized.contains(it) }
        }
        if (!isCreditAccount && hasConnectedCreditCard && tx.direction == OpenFinanceDirection.DEBIT) {
            return BANK_INVOICE_PAYMENT_SIGNALS.any { normalized.contains(it) }
        }
        return false
    }

    internal fun isExplicitInternalTransferSignal(description: String): Boolean {
        val normalized = normalizeTransactionText(description)
        return INTERNAL_TRANSFER_SIGNALS.any { normalized.contains(it) }
    }

    private fun isHeuristicDuplicate(
        tx: OpenFinanceTransaction,
        originalPurchaseDate: LocalDate?,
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
                    val existingTokens = meaningfulTokens(existingDesc)
                    val descMatches =
                        (normalizedDesc.isNotBlank() && existingDesc == normalizedDesc) ||
                            existingTokens.any { it in descTokens }
                    val sameExactAmount = existing.amountCents == tx.amountCents
                    val gap =
                        minOf(
                            daysApart(existing.occurredAt, tx.date),
                            originalPurchaseDate?.let { daysApart(existing.occurredAt, it) } ?: Int.MAX_VALUE,
                        )
                    val sameDayOrMatchingDesc =
                        sameExactAmount && gap <= CARD_POSTING_DEDUP_WINDOW_DAYS && descMatches
                    val recurringSameMonthMatch =
                        existing.recurrenceType == RecurrenceType.MONTHLY &&
                            YearMonth.fromDate(existing.occurredAt) == txMonth &&
                            sameExactAmount &&
                            descMatches
                    sameDayOrMatchingDesc || recurringSameMonthMatch
                }
            StatementRowKind.INCOME, StatementRowKind.REFUND ->
                existingIncomes.any { existing ->
                    val existingDesc = normalizeTransactionText(existing.description)
                    val existingTokens = meaningfulTokens(existingDesc)
                    val descMatches =
                        (normalizedDesc.isNotBlank() && existingDesc == normalizedDesc) ||
                            existingTokens.any { it in descTokens }
                    val gap =
                        minOf(
                            daysApart(existing.receivedAt, tx.date),
                            originalPurchaseDate?.let { daysApart(existing.receivedAt, it) } ?: Int.MAX_VALUE,
                        )
                    existing.amountCents == tx.amountCents && gap <= CARD_POSTING_DEDUP_WINDOW_DAYS && descMatches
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

        for (keyword in targetKeywords) {
            categories.firstOrNull { cat ->
                val normalizedCat = normalizeTransactionText(cat.name)
                normalizedCat == keyword || normalizedCat.contains(keyword)
            }?.let { return it.id }
        }
        return null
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
    private const val DEFAULT_UNSCHEDULED_BILL_DUE_DAY = 10

    private val NON_TRANSFER_BANK_OPERATION_TYPES =
        setOf(
            "OUTROS",
            "CARTAO",
            "CARTAO_DEBITO",
            "CARTAO_CREDITO",
            "BOLETO",
            "CONVENIO_ARRECADACAO",
            "RESGATE_APLIC_FINANCEIRA",
            "APLICACAO_FINANCEIRA",
            "TRANSFERENCIA_SALDO_RESERVADO",
            "OPERACAO_CREDITO",
            "SAQUE",
        )

    private val STOP_TOKENS = setOf("pix", "compra", "pagamento", "pagto", "debito", "credito", "ltda", "eireli", "com")

    private val INTERNAL_TRANSFER_SIGNALS =
        listOf(
            "transferencia entre contas",
            "mesma titularidade",
            "aplicacao automatica",
            "resgate automatico",
            "dinheiro reservado",
            "dinheiro retirado",
            "aplicacao rdb",
            "resgate rdb",
            "aplicacao cdb",
            "resgate cdb",
            "aplicacao em caixinha",
            "resgate de caixinha",
            "guardado na caixinha",
            "resgatado da caixinha",
            "dinheiro guardado",
            "dinheiro resgatado",
            "aplicacao poupanca",
            "resgate poupanca",
            "valor adicionado na conta por cartao",
            "valor adicionado para pix no credito",
        )

    private val CREDIT_CARRYOVER_DEBIT_SIGNALS =
        listOf(
            "total da fatura anterior",
            "saldo fatura anterior",
            "saldo anterior",
            "fatura anterior",
        )

    private val CREDIT_INVOICE_PAYMENT_SIGNALS =
        listOf(
            "pagamento recebido",
            "pagamento de fatura",
            "pagamento fatura",
            "pagamento efetuado",
            "pagto fatura",
            "pgto fatura",
            "pagto.boleto",
            "pagto boleto",
            "pgto.boleto",
            "pgto boleto",
            "pagamento boleto",
            "pagamento de boleto",
            "pagamento cartao",
            "credito pagamento",
            "credit card payment",
            "payment received",
            "ajuste cred parc",
            "ajuste credito parc",
        )

    private val STRUCTURED_INSTALLMENT_REGEX =
        Regex("(?:\\((\\d{1,2})/(\\d{1,2})\\)|(?:parc(?:ela)?\\.?\\s*)?\\b(\\d{1,2})/(\\d{1,2})\\b)", RegexOption.IGNORE_CASE)
    private val INSTALLMENT_DE_REGEX =
        Regex("(?:parc(?:ela)?\\.?\\s*)?\\b(\\d{1,2})\\s+de\\s+(\\d{1,2})\\b", RegexOption.IGNORE_CASE)
    private val PERSON_NAME_CONNECTORS =
        setOf("de", "da", "do", "das", "dos", "pix", "enviado", "recebido", "transferencia", "pelo", "pela", "para")

    private val BANK_INVOICE_PAYMENT_SIGNALS =
        listOf(
            "pagamento de fatura",
            "pagamento fatura",
            "pagto fatura",
            "pgto fatura",
            "deb aut fatura",
            "debito automatico fatura",
            "fatura cartao",
            "fatura cartoes",
            "fatura do cartao",
            "pagamento fatura cartao",
            "pagamento cartao",
            "pagamento cartoes",
            "pagamento de conta cartoes",
            "pagto cartao",
            "pagto cartoes",
            "pgto cartao",
            "pgto cartoes",
            "pag cartao",
            "boleto cartao",
            "boleto cartoes",
            "pag boleto ibc",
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
            "groceries" to listOf("mercado", "supermercado", "groceries", "grocery", "alimentacao"),
            "supermarket" to listOf("mercado", "supermercado", "groceries", "grocery", "alimentacao"),
            "eating out" to listOf("alimentacao", "comida", "delivery", "restaurante", "lanche", "food", "dining"),
            "food delivery" to listOf("alimentacao", "comida", "delivery", "restaurante", "lanche", "food"),
            "fast food" to listOf("alimentacao", "comida", "delivery", "restaurante", "lanche", "food"),
            "bakery" to listOf("alimentacao", "comida", "lanche", "mercado", "food"),
            "coffee" to listOf("alimentacao", "comida", "lanche", "food"),
            "restaurant" to listOf("alimentacao", "comida", "restaurante", "delivery", "lanche", "food"),
            "food and drinks" to listOf("alimentacao", "comida", "mercado", "delivery", "food"),
            "food" to listOf("alimentacao", "comida", "delivery", "mercado", "food"),
            "pet supplies" to listOf("pets", "pet", "veterinario", "animais"),
            "pets" to listOf("pets", "pet", "veterinario", "animais"),
            "vet" to listOf("pets", "pet", "veterinario", "animais"),
            "pharmacy" to listOf("saude", "farmacia", "health", "pharmacy"),
            "hospital clinics" to listOf("saude", "medico", "health"),
            "healthcare" to listOf("saude", "medico", "health"),
            "health" to listOf("saude", "health"),
            "hospital" to listOf("saude", "medico", "health"),
            "clinic" to listOf("saude", "medico", "health"),
            "medical" to listOf("saude", "medico", "health"),
            "dentist" to listOf("saude", "medico", "health"),
            "electricity" to listOf("moradia", "casa", "contas", "housing", "utilities"),
            "energy" to listOf("moradia", "casa", "contas", "housing", "utilities"),
            "water" to listOf("moradia", "casa", "contas", "housing", "utilities"),
            "housing" to listOf("moradia", "casa", "aluguel", "housing"),
            "rent" to listOf("moradia", "casa", "aluguel", "housing"),
            "real estate" to listOf("moradia", "casa", "aluguel", "housing"),
            "condominium" to listOf("moradia", "casa", "aluguel", "housing"),
            "utilities" to listOf("moradia", "contas", "casa", "housing", "utilities"),
            "houseware" to listOf("moradia", "casa", "compras", "shopping"),
            "home appliances" to listOf("moradia", "casa", "compras", "shopping"),
            "furniture" to listOf("moradia", "casa", "compras", "shopping"),
            "gas station" to listOf("transporte", "carro", "combustivel", "transport", "auto"),
            "vehicle" to listOf("transporte", "carro", "combustivel", "transport", "auto"),
            "transportation" to listOf("transporte", "carro", "uber", "combustivel", "transport"),
            "automotive" to listOf("transporte", "carro", "combustivel", "transport", "auto"),
            "parking" to listOf("transporte", "carro", "estacionamento", "transport"),
            "toll" to listOf("transporte", "carro", "transport"),
            "taxi" to listOf("transporte", "carro", "uber", "transport"),
            "ride" to listOf("transporte", "carro", "uber", "transport"),
            "fuel" to listOf("transporte", "carro", "combustivel", "transport"),
            "gas" to listOf("moradia", "casa", "transporte", "carro", "combustivel"),
            "telecommunications" to listOf("assinatura", "assinaturas", "internet", "celular", "moradia", "subscription"),
            "telecommunication" to listOf("assinatura", "assinaturas", "internet", "celular", "moradia", "subscription"),
            "mobile" to listOf("assinatura", "assinaturas", "internet", "celular", "moradia", "subscription"),
            "internet" to listOf("moradia", "assinatura", "assinaturas", "internet"),
            "digital services" to listOf("assinatura", "assinaturas", "tecnologia", "digital", "subscription"),
            "streaming" to listOf("assinatura", "assinaturas", "streaming", "lazer", "subscription"),
            "subscription" to listOf("assinatura", "assinaturas", "streaming", "subscription"),
            "software" to listOf("assinatura", "assinaturas", "tecnologia", "subscription"),
            "fitness" to listOf("assinatura", "assinaturas", "saude", "lazer"),
            "gym" to listOf("assinatura", "assinaturas", "saude", "lazer"),
            "beauty" to listOf("vestuario", "beleza", "roupa", "clothing", "beauty", "compras"),
            "cosmetics" to listOf("vestuario", "beleza", "roupa", "clothing", "beauty", "compras"),
            "personal care" to listOf("vestuario", "beleza", "saude", "compras"),
            "clothing" to listOf("vestuario", "roupa", "clothing", "fashion", "compras"),
            "fashion" to listOf("vestuario", "roupa", "clothing", "fashion", "compras"),
            "online shopping" to listOf("compras", "shopping", "varejo"),
            "shopping" to listOf("compras", "shopping", "vestuario"),
            "electronics" to listOf("compras", "shopping", "tecnologia"),
            "sports goods" to listOf("compras", "lazer", "shopping"),
            "kids and toys" to listOf("compras", "lazer", "shopping"),
            "office supplies" to listOf("educacao", "compras", "shopping"),
            "leisure" to listOf("lazer", "entretenimento", "leisure", "entertainment"),
            "entertainment" to listOf("lazer", "entretenimento", "leisure", "entertainment"),
            "cinema" to listOf("lazer", "entretenimento", "leisure", "entertainment"),
            "theater" to listOf("lazer", "entretenimento", "leisure", "entertainment"),
            "concerts" to listOf("lazer", "entretenimento", "leisure", "entertainment"),
            "tickets" to listOf("lazer", "entretenimento", "leisure", "entertainment"),
            "travel" to listOf("lazer", "viagem", "leisure", "travel"),
            "airline" to listOf("lazer", "viagem", "transporte", "travel"),
            "lodging" to listOf("lazer", "viagem", "leisure", "travel"),
            "accomodation" to listOf("lazer", "viagem", "leisure", "travel"),
            "accommodation" to listOf("lazer", "viagem", "leisure", "travel"),
            "hotel" to listOf("lazer", "viagem", "leisure", "travel"),
            "university" to listOf("educacao", "curso", "education"),
            "college" to listOf("educacao", "curso", "education"),
            "school" to listOf("educacao", "curso", "education"),
            "education" to listOf("educacao", "curso", "education"),
            "bookstore" to listOf("educacao", "lazer", "compras", "education"),
            "books" to listOf("educacao", "lazer", "compras", "education"),
            "investments" to listOf("investimento", "reserva", "investment", "reserve"),
            "fixed income" to listOf("investimento", "reserva", "investment", "reserve"),
            "insurance" to listOf("saude", "transporte", "carro", "moradia"),
            "services" to listOf("servicos", "outros"),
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
private val UUID_REGEX =
    Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

fun parseOpenFinanceItemIds(raw: String): List<String> {
    val uuids = UUID_REGEX.findAll(raw).map { it.value.lowercase() }.distinct().toList()
    if (uuids.isNotEmpty()) return uuids
    return raw
        .split('\n', '\r', ',', ';', ' ')
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinct()
}
