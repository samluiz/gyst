package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.PaymentMethod
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

data class OpenFinanceImportedRecord(
    val externalId: String,
    val accountId: String,
    val targetKind: String,
    val targetId: String,
)

interface OpenFinanceRepository {
    suspend fun listImportedExternalIds(provider: OpenFinanceProviderId): Set<String>

    suspend fun recordImportedTransaction(
        externalId: String,
        provider: OpenFinanceProviderId,
        accountId: String,
        targetKind: String,
        targetId: String,
        importedAt: Instant,
    )

    /**
     * Clears historical expenses, inflows, recurring expense series, and imported tx markers while
     * preserving categories, credit cards, subscriptions, installments, and budgets so Open Finance
     * can rebuild the ledger as the single source of truth.
     *
     * When [resetScheduleFromDate] is provided, schedule items before that date are marked `PAID`
     * (never reopened as unpaid historical dues) and only items on/after that date are reset to `DUE`.
     */
    suspend fun clearLedgerForOpenFinanceRebuild(
        resetScheduleFromDate: LocalDate? = null,
        paidAtIso: String = "",
    ) = Unit

    suspend fun listImportedTargetsByProvider(provider: OpenFinanceProviderId): Map<String, Pair<String, String>> = emptyMap()

    suspend fun listImportedRecordsByProvider(provider: OpenFinanceProviderId): List<OpenFinanceImportedRecord> = emptyList()

    suspend fun deleteImportedTransaction(externalId: String) = Unit

    suspend fun deleteImportedTransactionByTarget(
        targetKind: String,
        targetId: String,
    ) = Unit

    suspend fun upsertEntityMetadata(metadata: OpenFinanceEntityMetadata) = Unit

    suspend fun listAllEntityMetadata(): List<OpenFinanceEntityMetadata> = emptyList()

    suspend fun findEntityMetadata(
        kind: OpenFinanceEntityKind,
        entityId: String,
    ): OpenFinanceEntityMetadata? = null
}

interface OpenFinanceSyncService {
    val state: StateFlow<OpenFinanceSyncState>
    val importRevision: StateFlow<Long>

    suspend fun initialize()

    suspend fun saveConfigAndDiscoverAccounts(
        clientId: String,
        clientSecret: String?,
        itemIds: List<String>,
        autoImportWithoutReview: Boolean,
        liveAutoSyncEnabled: Boolean,
    ): Boolean

    suspend fun setAutoImportWithoutReview(enabled: Boolean)

    suspend fun setLiveAutoSyncEnabled(enabled: Boolean)

    suspend fun setAccountEnabled(
        accountId: String,
        enabled: Boolean,
    )

    suspend fun mapAccountCreditCard(
        accountId: String,
        creditCardId: String?,
    )

    suspend fun setItemBrandOverride(
        itemId: String,
        label: String?,
        brandId: String?,
    ) = Unit

    suspend fun hideSyncedReserve(externalId: String) = Unit

    suspend fun clearCredentials()

    suspend fun syncNow(
        forceRefreshUpstream: Boolean = false,
        fullHistory: Boolean = false,
        silent: Boolean = false,
    ): Boolean

    suspend fun rebuildLedgerFromOpenFinance(): Boolean

    /** Runs a throttled silent sync when live auto-sync is enabled. */
    suspend fun syncIfLiveEnabled(minIntervalSeconds: Long = 300L): Boolean

    /**
     * Requests a throttled upstream refresh on all configured Open Finance items so the provider
     * fetches fresh bank transactions before the next incremental sync pulls them.
     */
    suspend fun triggerUpstreamRefresh(minIntervalSeconds: Long = 90L): Boolean = false

    fun toggleReviewItem(externalId: String)

    fun setAllReviewItemsSelected(selected: Boolean)

    fun updateReviewItemCategory(
        externalId: String,
        categoryId: String,
    )

    fun updateReviewItemPaymentMethod(
        externalId: String,
        method: PaymentMethod,
        creditCardId: String? = null,
    )

    suspend fun importSelectedReviewItems(): Boolean

    fun dismissPendingReview()
}
