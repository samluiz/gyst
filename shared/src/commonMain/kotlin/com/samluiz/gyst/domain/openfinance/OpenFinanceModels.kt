package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.PaymentMethod
import kotlinx.datetime.LocalDate

enum class LedgerMode {
    MANUAL,
    OPEN_FINANCE,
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
)

data class OpenFinanceAccount(
    val id: String,
    val itemId: String,
    val institutionName: String,
    val name: String,
    val number: String? = null,
    val type: OpenFinanceAccountType,
    val balanceCents: Long? = null,
    val currencyCode: String = "BRL",
    val enabled: Boolean = true,
    val mappedCreditCardId: String? = null,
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
    val pendingReview: List<OpenFinanceReviewItem> = emptyList(),
    val isConnecting: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncedAtIso: String? = null,
    val lastSummary: OpenFinanceSyncSummary? = null,
    val lastErrorCode: OpenFinanceErrorCode? = null,
    val lastErrorDetail: String? = null,
)
