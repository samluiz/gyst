package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.usecase.DetectedOpenFinanceInstallment
import kotlinx.datetime.LocalDate

enum class LedgerMode {
    MANUAL,
    OPEN_FINANCE,
}

object OpenFinanceSettingKeys {
    const val LEDGER_MODE = "app.ledger_mode"
}

enum class OpenFinanceProviderId(val wireId: String) {
    PLUGGY("pluggy"),
}

enum class OpenFinanceAccountType {
    BANK,
    CREDIT,
    OTHER,
}

enum class OpenFinanceDirection {
    DEBIT,
    CREDIT,
}

enum class OpenFinanceErrorCode {
    NOT_CONFIGURED,
    INVALID_CREDENTIALS,
    NO_ITEMS,
    CONSENT_EXPIRED,
    NETWORK,
    API_ERROR,
}

data class OpenFinanceItemInfo(
    val itemId: String,
    val institutionName: String,
    val status: String,
    val lastUpdatedAtIso: String? = null,
    val brandId: String? = null,
    val customLabel: String? = null,
) {
    val displayLabel: String
        get() = customLabel?.takeIf(String::isNotBlank) ?: institutionName
}

data class OpenFinanceAccount(
    val id: String,
    val itemId: String,
    val institutionName: String,
    val name: String,
    val number: String? = null,
    val type: OpenFinanceAccountType,
    val subtype: String? = null,
    val balanceCents: Long? = null,
    val currencyCode: String = "BRL",
    val enabled: Boolean = true,
    val mappedCreditCardId: String? = null,
    val creditClosingDay: Int? = null,
    val creditDueDay: Int? = null,
    val creditLimitCents: Long? = null,
    val availableCreditLimitCents: Long? = null,
    val autoInvestedBalanceCents: Long? = null,
    val ownerName: String? = null,
    val ownerTaxNumber: String? = null,
)

data class OpenFinanceInvestment(
    val id: String,
    val itemId: String,
    val institutionName: String,
    val name: String,
    val type: String,
    val subtype: String? = null,
    val balanceCents: Long,
    val grossAmountCents: Long? = null,
    val profitCents: Long? = null,
    val taxesCents: Long? = null,
    val currencyCode: String = "BRL",
    val dueDate: LocalDate? = null,
    val code: String? = null,
    val isin: String? = null,
    val issuer: String? = null,
    val rateDisplay: String? = null,
)

enum class OpenFinanceEntityKind {
    EXPENSE,
    INCOME,
    INSTALLMENT,
    SUBSCRIPTION,
    RESERVE,
}

/**
 * Rich institution-provided Open Finance metadata attached to any expense, income, installment,
 * or investment/reserve so the user can inspect full counterparty, merchant, card, and asset details.
 */
data class OpenFinanceEntityMetadata(
    val entityKind: OpenFinanceEntityKind,
    val entityId: String,
    val externalId: String? = null,
    val institutionName: String? = null,
    val accountName: String? = null,
    val accountNumber: String? = null,
    val operationType: String? = null,
    val descriptionRaw: String? = null,
    val providerCategory: String? = null,
    val merchantName: String? = null,
    val merchantBusinessName: String? = null,
    val merchantCnpj: String? = null,
    val merchantCnae: String? = null,
    val counterpartyName: String? = null,
    val counterpartyDocument: String? = null,
    val counterpartyBank: String? = null,
    val cardLastDigits: String? = null,
    val installmentNumber: Int? = null,
    val totalInstallments: Int? = null,
    val totalPurchaseCents: Long? = null,
    val purchaseDate: LocalDate? = null,
    val billId: String? = null,
    val payeeMcc: Int? = null,
    val billForecastMonth: YearMonth? = null,
    val transactionDateTime: String? = null,
    val paymentType: String? = null,
    val feeType: String? = null,
    val installmentGroupKey: String? = null,
    val investmentCode: String? = null,
    val investmentIsin: String? = null,
    val investmentIssuer: String? = null,
    val investmentRate: String? = null,
    val investmentGrossCents: Long? = null,
    val investmentProfitCents: Long? = null,
    val investmentTaxesCents: Long? = null,
    val investmentDueDate: LocalDate? = null,
    val syncedAtIso: String = "",
)

data class OpenFinanceCreditBillPayment(
    val paymentDate: LocalDate,
    val amountCents: Long,
    val valueType: String? = null,
)

data class OpenFinanceCreditBill(
    val id: String,
    val accountId: String,
    val dueDate: LocalDate,
    val closingDate: LocalDate? = null,
    val totalAmountCents: Long,
    val minimumPaymentCents: Long? = null,
    val payments: List<OpenFinanceCreditBillPayment> = emptyList(),
) {
    val paidAmountCents: Long
        get() = payments.sumOf { it.amountCents }

    val hasFullPaymentFlag: Boolean
        get() = payments.any { it.valueType.equals("FULL_PAYMENT", ignoreCase = true) }

    val isPaid: Boolean
        get() =
            hasFullPaymentFlag ||
                (totalAmountCents > 0L && paidAmountCents >= (totalAmountCents * 95L) / 100L)
}

data class OpenFinanceUpcomingDebit(
    val externalId: String,
    val accountId: String,
    val institutionName: String,
    val date: LocalDate,
    val description: String,
    val amountCents: Long,
)

data class OpenFinanceTransaction(
    val externalId: String,
    val accountId: String,
    val itemId: String,
    val institutionName: String,
    val accountType: OpenFinanceAccountType,
    val date: LocalDate,
    val description: String,
    val amountCents: Long,
    val direction: OpenFinanceDirection,
    val status: String = "POSTED",
    val providerCategory: String? = null,
    val installmentNumber: Int? = null,
    val totalInstallments: Int? = null,
    val descriptionRaw: String? = null,
    val operationType: String? = null,
    val merchantName: String? = null,
    val merchantBusinessName: String? = null,
    val merchantCnpj: String? = null,
    val merchantCnae: String? = null,
    val counterpartyName: String? = null,
    val counterpartyDocument: String? = null,
    val counterpartyBank: String? = null,
    val cardLastDigits: String? = null,
    val totalPurchaseCents: Long? = null,
    val purchaseDate: LocalDate? = null,
    val billId: String? = null,
    val payeeMcc: Int? = null,
    val billForecastMonth: YearMonth? = null,
    val transactionDateTime: String? = null,
    val paymentType: String? = null,
    val feeType: String? = null,
)

data class OpenFinanceConfig(
    val provider: OpenFinanceProviderId = OpenFinanceProviderId.PLUGGY,
    val clientId: String = "",
    val hasClientSecret: Boolean = false,
    val itemIds: List<String> = emptyList(),
    val autoImportWithoutReview: Boolean = false,
    val liveAutoSyncEnabled: Boolean = false,
    val lookbackDays: Int = DEFAULT_LOOKBACK_DAYS,
) {
    val isConfigured: Boolean
        get() = clientId.isNotBlank() && hasClientSecret && itemIds.isNotEmpty()

    companion object {
        const val DEFAULT_LOOKBACK_DAYS = 30
    }
}

data class OpenFinanceSyncSummary(
    val importedExpenses: Int,
    val importedIncomes: Int,
    val skippedDuplicates: Int,
    val skippedNoise: Int,
    val skippedInternalTransfers: Int = 0,
    val reconciledCommitments: Int = 0,
    val syncedAtIso: String,
)

data class OpenFinanceReviewItem(
    val transaction: OpenFinanceTransaction,
    val selected: Boolean,
    val kind: StatementRowKind,
    val categoryId: String?,
    val paymentMethod: PaymentMethod,
    val creditCardId: String?,
    val isPossibleDuplicate: Boolean,
    val isInvoiceNoise: Boolean,
    val isInternalTransfer: Boolean = false,
    val matchedScheduleItemId: String? = null,
)

data class OpenFinanceSyncState(
    val config: OpenFinanceConfig = OpenFinanceConfig(),
    val items: List<OpenFinanceItemInfo> = emptyList(),
    val accounts: List<OpenFinanceAccount> = emptyList(),
    val investments: List<OpenFinanceInvestment> = emptyList(),
    val creditBills: List<OpenFinanceCreditBill> = emptyList(),
    val upcomingScheduledDebits: List<OpenFinanceUpcomingDebit> = emptyList(),
    val detectedInstallments: List<DetectedOpenFinanceInstallment> = emptyList(),
    val pendingReview: List<OpenFinanceReviewItem> = emptyList(),
    val isConnecting: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncedAtIso: String? = null,
    val lastSummary: OpenFinanceSyncSummary? = null,
    val lastErrorCode: OpenFinanceErrorCode? = null,
    val lastErrorDetail: String? = null,
)
