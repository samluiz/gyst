package com.samluiz.gyst.demo

import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.ProviderCapabilities
import com.samluiz.gyst.domain.model.ProviderProfile
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncState
import com.samluiz.gyst.domain.repository.LocalDataMaintenanceRepository
import com.samluiz.gyst.domain.repository.ProviderProfileRepository
import com.samluiz.gyst.domain.service.AdvisorAttachment
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.service.AdvisorFinancialContext
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.service.AdvisorService
import com.samluiz.gyst.domain.service.AdvisorState
import com.samluiz.gyst.domain.service.ImageImportService
import com.samluiz.gyst.domain.service.ImageImportState
import com.samluiz.gyst.domain.service.StatementImportService
import com.samluiz.gyst.domain.service.StatementImportState
import com.samluiz.gyst.domain.service.TransactionCandidateEdit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Instant

/**
 * Inert versions of every integration the app injects. They stay in their "not configured" state and
 * drop whatever they receive, so the demo cannot reach the network or keep a credential.
 */
internal object OfflineOpenFinance : OpenFinanceSyncService {
    override val state: StateFlow<OpenFinanceSyncState> = MutableStateFlow(OpenFinanceSyncState())
    override val importRevision: StateFlow<Long> = MutableStateFlow(0L)

    override suspend fun initialize() = Unit

    override suspend fun saveConfigAndDiscoverAccounts(
        clientId: String,
        clientSecret: String?,
        itemIds: List<String>,
        autoImportWithoutReview: Boolean,
        liveAutoSyncEnabled: Boolean,
    ): Boolean = false

    override suspend fun setAutoImportWithoutReview(enabled: Boolean) = Unit

    override suspend fun setLiveAutoSyncEnabled(enabled: Boolean) = Unit

    override suspend fun setAccountEnabled(
        accountId: String,
        enabled: Boolean,
    ) = Unit

    override suspend fun mapAccountCreditCard(
        accountId: String,
        creditCardId: String?,
    ) = Unit

    override suspend fun clearCredentials() = Unit

    override suspend fun syncNow(
        forceRefreshUpstream: Boolean,
        fullHistory: Boolean,
        silent: Boolean,
    ): Boolean = false

    override suspend fun rebuildLedgerFromOpenFinance(): Boolean = false

    override suspend fun syncIfLiveEnabled(minIntervalSeconds: Long): Boolean = false

    override fun toggleReviewItem(externalId: String) = Unit

    override fun setAllReviewItemsSelected(selected: Boolean) = Unit

    override fun updateReviewItemCategory(
        externalId: String,
        categoryId: String,
    ) = Unit

    override fun updateReviewItemPaymentMethod(
        externalId: String,
        method: PaymentMethod,
        creditCardId: String?,
    ) = Unit

    override suspend fun importSelectedReviewItems(): Boolean = false

    override fun dismissPendingReview() = Unit
}

internal object OfflineAdvisor : AdvisorService {
    override val state: StateFlow<AdvisorState> = MutableStateFlow(AdvisorState())

    override suspend fun initialize() = Unit

    override suspend fun configure(
        config: AdvisorConfig,
        apiKey: String?,
    ) = Unit

    override suspend fun ask(
        prompt: String,
        context: AdvisorFinancialContext,
        languageCode: String,
        attachments: List<AdvisorAttachment>,
    ) = Unit

    override suspend fun ensureOverview(
        context: AdvisorFinancialContext,
        languageCode: String,
        force: Boolean,
    ) = Unit

    override suspend fun createConversation(title: String?): String = ""

    override suspend fun selectConversation(conversationId: String) = Unit

    override suspend fun renameConversation(
        conversationId: String,
        title: String,
    ) = Unit

    override suspend fun deleteConversation(conversationId: String) = Unit

    override suspend fun retryMessage(
        messageId: String,
        context: AdvisorFinancialContext,
        languageCode: String,
    ) = Unit

    override suspend fun cancelResponse() = Unit

    override suspend fun disconnect() = Unit
}

internal object OfflineImageImport : ImageImportService {
    override val state: StateFlow<ImageImportState> = MutableStateFlow(ImageImportState())

    override suspend fun initialize() = Unit

    override suspend fun recoverPendingSources() = Unit

    override suspend fun selectImages() = Unit

    override suspend fun captureImage() = Unit

    override suspend fun removeImage(imageId: String) = Unit

    override suspend fun analyze(
        providerProfileId: String,
        localeTag: String,
        defaultCurrency: String,
        fallbackCategoryName: String,
    ) = Unit

    override suspend fun retryAnalysis() = Unit

    override suspend fun cancelAnalysis() = Unit

    override suspend fun updateCandidate(
        candidateId: String,
        edit: TransactionCandidateEdit,
    ) = Unit

    override suspend fun setCandidateSelected(
        candidateId: String,
        selected: Boolean,
    ) = Unit

    override suspend fun setAllCandidatesSelected(selected: Boolean) = Unit

    override suspend fun addCandidate(edit: TransactionCandidateEdit) = Unit

    override suspend fun deleteCandidate(candidateId: String) = Unit

    override suspend fun applyCategory(
        candidateIds: Set<String>,
        categoryId: String,
    ) = Unit

    override suspend fun applyPaymentMethod(
        candidateIds: Set<String>,
        paymentMethod: String,
    ) = Unit

    override suspend fun confirmImport() = Unit

    override suspend fun cancelImport() = Unit

    override suspend fun suspendForDatabaseReplacement() = Unit

    override suspend fun clear() = Unit
}

internal object OfflineStatementImport : StatementImportService {
    override val state: StateFlow<StatementImportState> = MutableStateFlow(StatementImportState())

    override suspend fun pickAndParseFile() = Unit

    override fun toggleItem(rowId: String) = Unit

    override fun setAllSelected(selected: Boolean) = Unit

    override fun updateItemCategory(
        rowId: String,
        categoryId: String,
    ) = Unit

    override fun updateItemPaymentMethod(
        rowId: String,
        method: PaymentMethod,
        creditCardId: String?,
    ) = Unit

    override fun updateItemKind(
        rowId: String,
        kind: StatementRowKind,
    ) = Unit

    override fun applyCreditCardToCreditRows(creditCardId: String?) = Unit

    override suspend fun importSelected(): Boolean = false

    override fun reset() = Unit
}

internal object OfflineProviderProfiles : ProviderProfileRepository {
    override suspend fun upsert(profile: ProviderProfile) = Unit

    override suspend fun get(id: String): ProviderProfile? = null

    override suspend fun list(): List<ProviderProfile> = emptyList()

    override suspend fun listVisionCapable(): List<ProviderProfile> = emptyList()

    override suspend fun listSupporting(required: ProviderCapabilities): List<ProviderProfile> = emptyList()

    override suspend fun deactivate(
        id: String,
        updatedAt: Instant,
    ) = Unit
}

internal object OfflineSecretStore : AdvisorSecretStore {
    override suspend fun readApiKey(): String? = null

    override suspend fun writeApiKey(apiKey: String) = Unit

    override suspend fun clearApiKey() = Unit
}

/** Reloading the page is the demo's reset, so the in-app maintenance hook has nothing to do. */
internal object OfflineMaintenance : LocalDataMaintenanceRepository {
    override suspend fun resetLocalData() = Unit
}
