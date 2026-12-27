package com.samluiz.gyst.data.openfinance

import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.openfinance.BankInstallmentPurchase
import com.samluiz.gyst.domain.openfinance.BrazilianBankBrand
import com.samluiz.gyst.domain.openfinance.BrazilianMerchantBrain
import com.samluiz.gyst.domain.openfinance.ManualInstallmentLinker
import com.samluiz.gyst.domain.openfinance.MerchantCleaner
import com.samluiz.gyst.domain.openfinance.NoOpOpenFinanceActivityNotifier
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityEvent
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityEventKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceActivityNotifier
import com.samluiz.gyst.domain.openfinance.OpenFinanceConfig
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBill
import com.samluiz.gyst.domain.openfinance.OpenFinanceCreditBillPayment
import com.samluiz.gyst.domain.openfinance.OpenFinanceDirection
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityKind
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata
import com.samluiz.gyst.domain.openfinance.OpenFinanceErrorCode
import com.samluiz.gyst.domain.openfinance.OpenFinanceInvestment
import com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo
import com.samluiz.gyst.domain.openfinance.OpenFinanceProvider
import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderException
import com.samluiz.gyst.domain.openfinance.OpenFinanceRepository
import com.samluiz.gyst.domain.openfinance.OpenFinanceReviewItem
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncState
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncSummary
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransaction
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import com.samluiz.gyst.domain.openfinance.parseOpenFinanceItemIds
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.MerchantRuleRepository
import com.samluiz.gyst.domain.repository.PlannedExpenseRepository
import com.samluiz.gyst.domain.repository.SavingsRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.repository.dueItemsForCycle
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.DetectedOpenFinanceInstallment
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import com.samluiz.gyst.domain.usecase.id
import com.samluiz.gyst.domain.usecase.monthBounds
import com.samluiz.gyst.logging.AppLogger
import com.samluiz.gyst.presentation.StoreSavingsActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant

class DefaultOpenFinanceSyncService(
    private val provider: OpenFinanceProvider,
    private val secretStore: AdvisorSecretStore,
    private val settingsRepository: SettingsRepository,
    private val openFinanceRepository: OpenFinanceRepository,
    private val categoryRepository: CategoryRepository,
    private val creditCardRepository: CreditCardRepository,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val scheduleRepository: ScheduleRepository? = null,
    private val subscriptionRepository: SubscriptionRepository? = null,
    private val installmentRepository: InstallmentRepository? = null,
    private val plannedExpenseRepository: PlannedExpenseRepository? = null,
    private val savingsRepository: SavingsRepository? = null,
    private val merchantRuleRepository: MerchantRuleRepository? = null,
    private val createInstallmentPlanUseCase: CreateInstallmentPlanUseCase? = null,
    private val upsertSubscriptionUseCase: UpsertSubscriptionUseCase? = null,
    private val activityNotifier: OpenFinanceActivityNotifier = NoOpOpenFinanceActivityNotifier,
    private val now: () -> Instant = { Clock.System.now() },
    private val idFactory: (String) -> String = ::id,
) : OpenFinanceSyncService {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val mutableState = MutableStateFlow(OpenFinanceSyncState())
    override val state: StateFlow<OpenFinanceSyncState> = mutableState.asStateFlow()

    private val mutableImportRevision = MutableStateFlow(0L)
    override val importRevision: StateFlow<Long> = mutableImportRevision.asStateFlow()

    private var cachedApiKey: String? = null
    private var cachedApiKeyExpiresAtEpochSeconds: Long = 0L
    private var lastAttemptedLiveSyncEpochSeconds: Long = 0L

    override suspend fun initialize() {
        mutex.withLock {
            val clientId = settingsRepository.getString(KEY_CLIENT_ID)?.trim().orEmpty()
            val secretPresent = !secretStore.readApiKey(SECRET_SLOT).isNullOrBlank()
            val itemIds = parseOpenFinanceItemIds(settingsRepository.getString(KEY_ITEM_IDS).orEmpty())
            val autoImportDirect = settingsRepository.getString(KEY_AUTO_IMPORT_DIRECT) == "true"
            val liveAutoSync = settingsRepository.getString(KEY_LIVE_AUTO_SYNC) == "true"
            val lastSyncedAt = settingsRepository.getString(KEY_LAST_SYNCED_AT)?.takeIf(String::isNotBlank)
            val accounts = decodeAccounts(settingsRepository.getString(KEY_ACCOUNTS_JSON))
            val items = decodeItems(settingsRepository.getString(KEY_ITEMS_JSON))
            val creditBills = decodeCreditBills(settingsRepository.getString(KEY_CREDIT_BILLS_JSON))
            mutableState.value =
                OpenFinanceSyncState(
                    config =
                        OpenFinanceConfig(
                            provider = provider.id,
                            clientId = clientId,
                            hasClientSecret = secretPresent,
                            itemIds = itemIds,
                            autoImportWithoutReview = autoImportDirect,
                            liveAutoSyncEnabled = liveAutoSync,
                        ),
                    items = items,
                    accounts = accounts,
                    creditBills = creditBills,
                    lastSyncedAtIso = lastSyncedAt,
                )
        }
    }

    override suspend fun saveConfigAndDiscoverAccounts(
        clientId: String,
        clientSecret: String?,
        itemIds: List<String>,
        autoImportWithoutReview: Boolean,
        liveAutoSyncEnabled: Boolean,
    ): Boolean =
        mutex.withLock {
            val trimmedClientId = clientId.trim()
            val cleanedItems = itemIds.map(String::trim).filter(String::isNotBlank).distinct()
            val trimmedSecret = clientSecret?.trim()?.takeIf(String::isNotBlank)
            val effectiveSecret = trimmedSecret ?: secretStore.readApiKey(SECRET_SLOT)?.trim()

            if (trimmedClientId.isBlank() || effectiveSecret.isNullOrBlank()) {
                mutableState.update {
                    it.copy(
                        isConnecting = false,
                        lastErrorCode = OpenFinanceErrorCode.NOT_CONFIGURED,
                        lastErrorDetail = null,
                    )
                }
                return@withLock false
            }
            if (cleanedItems.isEmpty()) {
                mutableState.update {
                    it.copy(
                        isConnecting = false,
                        lastErrorCode = OpenFinanceErrorCode.NO_ITEMS,
                        lastErrorDetail = null,
                    )
                }
                return@withLock false
            }

            mutableState.update { it.copy(isConnecting = true, lastErrorCode = null, lastErrorDetail = null) }
            try {
                val apiKey = provider.authenticate(trimmedClientId, effectiveSecret)
                cachedApiKey = apiKey
                cachedApiKeyExpiresAtEpochSeconds = now().epochSeconds + API_KEY_TTL_SECONDS

                val existingById = mutableState.value.accounts.associateBy { it.id }
                val existingItemOverrides = loadItemOverrides()
                val activeCards = creditCardRepository.listActive().toMutableList()
                val activeCardIds = activeCards.mapTo(mutableSetOf()) { it.id }
                val claimedCardIds = mutableSetOf<String>()
                val discoveredItems = mutableListOf<OpenFinanceItemInfo>()
                val discovered = mutableListOf<OpenFinanceAccount>()
                for (itemId in cleanedItems) {
                    val rawItem = provider.fetchItem(apiKey, itemId)
                    val rawAccounts = provider.fetchAccounts(apiKey, rawItem)
                    val item = resolveItemIdentity(rawItem, rawAccounts, existingItemOverrides[rawItem.itemId])
                    discoveredItems += item
                    rawAccounts
                        .filter { it.type == OpenFinanceAccountType.BANK || it.type == OpenFinanceAccountType.CREDIT }
                        .forEach { rawAccount ->
                            val account = rawAccount.copy(institutionName = item.displayLabel)
                            val previous = existingById[account.id]
                            val autoCardId =
                                if (account.type == OpenFinanceAccountType.CREDIT) {
                                    val reusable =
                                        previous?.mappedCreditCardId
                                            ?.takeIf { it in activeCardIds && it !in claimedCardIds }
                                    val resolved =
                                        reusable ?: ensureCreditCardForAccount(account, activeCards, claimedCardIds)
                                    if (resolved != null) {
                                        claimedCardIds += resolved
                                        activeCardIds += resolved
                                    }
                                    resolved
                                } else {
                                    null
                                }
                            discovered +=
                                account.copy(
                                    enabled = previous?.enabled ?: true,
                                    mappedCreditCardId = autoCardId,
                                )
                        }
                }

                if (trimmedSecret != null) {
                    secretStore.writeApiKey(SECRET_SLOT, trimmedSecret)
                }
                settingsRepository.setString(KEY_CLIENT_ID, trimmedClientId)
                settingsRepository.setString(KEY_ITEM_IDS, cleanedItems.joinToString("\n"))
                settingsRepository.setString(KEY_AUTO_IMPORT_DIRECT, autoImportWithoutReview.toString())
                settingsRepository.setString(KEY_LIVE_AUTO_SYNC, liveAutoSyncEnabled.toString())
                persistItems(discoveredItems)
                persistAccounts(discovered)

                mutableState.update {
                    it.copy(
                        config =
                            it.config.copy(
                                clientId = trimmedClientId,
                                hasClientSecret = true,
                                itemIds = cleanedItems,
                                autoImportWithoutReview = autoImportWithoutReview,
                                liveAutoSyncEnabled = liveAutoSyncEnabled,
                            ),
                        items = discoveredItems,
                        accounts = discovered,
                        isConnecting = false,
                        lastErrorCode = null,
                        lastErrorDetail = null,
                    )
                }
                true
            } catch (error: OpenFinanceProviderException) {
                AppLogger.e(TAG, "Open Finance connection failed (${error.code})", error)
                mutableState.update {
                    it.copy(isConnecting = false, lastErrorCode = error.code, lastErrorDetail = error.message)
                }
                false
            } catch (error: Throwable) {
                AppLogger.e(TAG, "Open Finance connection unexpected error", error)
                mutableState.update {
                    it.copy(
                        isConnecting = false,
                        lastErrorCode = OpenFinanceErrorCode.NETWORK,
                        lastErrorDetail = error.message,
                    )
                }
                false
            }
        }

    override suspend fun setAutoImportWithoutReview(enabled: Boolean) {
        mutex.withLock {
            settingsRepository.setString(KEY_AUTO_IMPORT_DIRECT, enabled.toString())
            mutableState.update {
                it.copy(config = it.config.copy(autoImportWithoutReview = enabled))
            }
        }
    }

    override suspend fun setLiveAutoSyncEnabled(enabled: Boolean) {
        mutex.withLock {
            settingsRepository.setString(KEY_LIVE_AUTO_SYNC, enabled.toString())
            mutableState.update {
                it.copy(config = it.config.copy(liveAutoSyncEnabled = enabled))
            }
        }
    }

    override suspend fun setAccountEnabled(
        accountId: String,
        enabled: Boolean,
    ) {
        mutex.withLock {
            val updated =
                mutableState.value.accounts.map { account ->
                    if (account.id == accountId) account.copy(enabled = enabled) else account
                }
            persistAccounts(updated)
            mutableState.update { it.copy(accounts = updated) }
        }
    }

    override suspend fun mapAccountCreditCard(
        accountId: String,
        creditCardId: String?,
    ) {
        mutex.withLock {
            val updated =
                mutableState.value.accounts.map { account ->
                    if (account.id == accountId) account.copy(mappedCreditCardId = creditCardId) else account
                }
            persistAccounts(updated)
            mutableState.update { it.copy(accounts = updated) }
        }
    }

    override suspend fun setItemBrandOverride(
        itemId: String,
        label: String?,
        brandId: String?,
    ) {
        mutex.withLock {
            val overrides = loadItemOverrides().toMutableMap()
            val cleanLabel = label?.trim()?.takeIf(String::isNotBlank)
            val cleanBrand = brandId?.trim()?.takeIf(String::isNotBlank)
            if (cleanLabel == null && cleanBrand == null) {
                overrides.remove(itemId)
            } else {
                overrides[itemId] = StoredItemBrandOverride(label = cleanLabel, brandId = cleanBrand)
            }
            persistItemOverrides(overrides)

            val updatedItems =
                mutableState.value.items.map { item ->
                    if (item.itemId == itemId) {
                        val brand = BrazilianBankBrand.fromId(cleanBrand)
                        item.copy(
                            brandId = cleanBrand ?: item.brandId,
                            customLabel = cleanLabel ?: brand?.displayName,
                        )
                    } else {
                        item
                    }
                }
            val labelByItemId = updatedItems.associate { it.itemId to it.displayLabel }
            val updatedAccounts =
                mutableState.value.accounts.map { acc ->
                    labelByItemId[acc.itemId]?.let { acc.copy(institutionName = it) } ?: acc
                }
            persistItems(updatedItems)
            persistAccounts(updatedAccounts)
            mutableState.update { it.copy(items = updatedItems, accounts = updatedAccounts) }
        }
    }

    override suspend fun hideSyncedReserve(externalId: String) {
        mutex.withLock {
            val clean = externalId.trim()
            if (clean.isEmpty()) return
            val updated = loadIgnoredReserveExternalIds() + clean
            persistIgnoredReserveExternalIds(updated)
            val repo = savingsRepository ?: return
            repo.findReserveByExternalId(clean)?.let { existing ->
                repo.deleteReserve(existing.id)
            }
            mutableImportRevision.update { it + 1L }
        }
    }

    override suspend fun clearCredentials() {
        mutex.withLock {
            cachedApiKey = null
            cachedApiKeyExpiresAtEpochSeconds = 0L
            runCatching { secretStore.clearApiKey(SECRET_SLOT) }
            settingsRepository.setString(KEY_CLIENT_ID, "")
            settingsRepository.setString(KEY_ITEM_IDS, "")
            settingsRepository.setString(KEY_ITEMS_JSON, "")
            settingsRepository.setString(KEY_ACCOUNTS_JSON, "")
            settingsRepository.setString(KEY_CREDIT_BILLS_JSON, "")
            settingsRepository.setString(KEY_AUTO_IMPORT_DIRECT, "false")
            settingsRepository.setString(KEY_LIVE_AUTO_SYNC, "false")
            mutableState.value = OpenFinanceSyncState()
        }
    }

    override suspend fun syncIfLiveEnabled(minIntervalSeconds: Long): Boolean {
        val current = mutableState.value
        if (!current.config.isConfigured || !current.config.liveAutoSyncEnabled) return false
        if (current.isSyncing || current.isConnecting) return false
        val nowSeconds = now().epochSeconds
        if (nowSeconds - lastAttemptedLiveSyncEpochSeconds < minIntervalSeconds) return false
        lastAttemptedLiveSyncEpochSeconds = nowSeconds
        val lastUpstreamRefresh =
            settingsRepository.getString(KEY_LAST_UPSTREAM_REFRESH_EPOCH_SEC)?.toLongOrNull() ?: 0L
        val shouldRefreshUpstream = nowSeconds - lastUpstreamRefresh >= UPSTREAM_REFRESH_INTERVAL_SECONDS
        if (shouldRefreshUpstream) {
            settingsRepository.setString(KEY_LAST_UPSTREAM_REFRESH_EPOCH_SEC, nowSeconds.toString())
        }
        return syncNow(forceRefreshUpstream = shouldRefreshUpstream, fullHistory = false, silent = true)
    }

    override suspend fun triggerUpstreamRefresh(minIntervalSeconds: Long): Boolean =
        mutex.withLock {
            val current = mutableState.value
            val config = current.config
            if (!config.isConfigured || !config.liveAutoSyncEnabled) return@withLock false
            if (current.isSyncing || current.isConnecting) return@withLock false
            val nowSeconds = now().epochSeconds
            val lastRefresh =
                settingsRepository.getString(KEY_LAST_UPSTREAM_REFRESH_EPOCH_SEC)?.toLongOrNull() ?: 0L
            if (nowSeconds - lastRefresh < minIntervalSeconds) return@withLock false
            val secret = secretStore.readApiKey(SECRET_SLOT)?.trim()
            if (config.clientId.isBlank() || secret.isNullOrBlank() || config.itemIds.isEmpty()) {
                return@withLock false
            }
            return@withLock runCatching {
                val apiKey = obtainApiKey(config.clientId, secret)
                config.itemIds.forEach { itemId -> provider.requestItemRefresh(apiKey, itemId) }
                settingsRepository.setString(KEY_LAST_UPSTREAM_REFRESH_EPOCH_SEC, nowSeconds.toString())
                true
            }.getOrElse { err ->
                AppLogger.w(TAG, "Upstream Open Finance refresh failed: ${err.message}")
                false
            }
        }

    override suspend fun rebuildLedgerFromOpenFinance(): Boolean {
        val configured = mutableState.value.config.isConfigured
        if (!configured) {
            mutableState.update { it.copy(lastErrorCode = OpenFinanceErrorCode.NOT_CONFIGURED) }
            return false
        }
        mutex.withLock {
            val today = now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val cycleConfig = loadFinancialCycleConfig()
            val currentCycle = FinancialCycle.cycleMonthForDate(today, cycleConfig)
            val currentCycleMonthStart = FinancialCycle.bounds(currentCycle, cycleConfig).first
            openFinanceRepository.clearLedgerForOpenFinanceRebuild(
                resetScheduleFromDate = currentCycleMonthStart,
                paidAtIso = now().toString(),
            )
            settingsRepository.setString(KEY_LAST_SYNCED_AT, "")
            settingsRepository.setString(KEY_CLEANUP_VERSION, "")
            settingsRepository.setString(KEY_NOTIFIED_EVENT_IDS, "")
            settingsRepository.setString(KEY_AUTO_IMPORT_DIRECT, "true")
            settingsRepository.setString(KEY_LIVE_AUTO_SYNC, "true")
            mutableState.update {
                it.copy(
                    config = it.config.copy(autoImportWithoutReview = true, liveAutoSyncEnabled = true),
                    lastSyncedAtIso = null,
                    pendingReview = emptyList(),
                )
            }
        }
        val ok = syncNow(forceRefreshUpstream = true, fullHistory = true, silent = false)
        if (ok) {
            mutableImportRevision.update { it + 1L }
        }
        return ok
    }

    override suspend fun syncNow(
        forceRefreshUpstream: Boolean,
        fullHistory: Boolean,
        silent: Boolean,
    ): Boolean =
        mutex.withLock {
            val current = mutableState.value
            val config = current.config
            val previousLastSyncedAtIso = current.lastSyncedAtIso
            val previousBankBalancesByAccountId =
                current.accounts
                    .filter { it.enabled && it.type == OpenFinanceAccountType.BANK && it.balanceCents != null }
                    .associate { it.id to (it.balanceCents ?: 0L) }
            val secret = secretStore.readApiKey(SECRET_SLOT)?.trim()
            if (config.clientId.isBlank() || secret.isNullOrBlank()) {
                if (!silent) {
                    mutableState.update { it.copy(lastErrorCode = OpenFinanceErrorCode.NOT_CONFIGURED) }
                }
                return@withLock false
            }
            if (config.itemIds.isEmpty()) {
                if (!silent) {
                    mutableState.update { it.copy(lastErrorCode = OpenFinanceErrorCode.NO_ITEMS) }
                }
                return@withLock false
            }

            mutableState.update { it.copy(isSyncing = true, lastErrorCode = null, lastErrorDetail = null) }
            try {
                val apiKey = obtainApiKey(config.clientId, secret)
                if (forceRefreshUpstream) {
                    config.itemIds.forEach { itemId -> provider.requestItemRefresh(apiKey, itemId) }
                }

                var accounts = current.accounts
                val configuredItemIds = config.itemIds.toSet()
                val refreshedItemsById = mutableMapOf<String, OpenFinanceItemInfo>()
                val refreshedAccountsByItemId = mutableMapOf<String, List<OpenFinanceAccount>>()
                val refreshedInvestments = mutableListOf<OpenFinanceInvestment>()
                val successfulInvestmentItemIds = mutableSetOf<String>()
                val refreshedBillsByAccountId = mutableMapOf<String, List<OpenFinanceCreditBill>>()
                val existingById = accounts.associateBy { it.id }
                val existingItemOverrides = loadItemOverrides()
                val activeCards = creditCardRepository.listActive().toMutableList()
                val activeCardIds = activeCards.mapTo(mutableSetOf()) { it.id }
                val claimedCardIds = mutableSetOf<String>()
                config.itemIds.forEach { itemId ->
                    runCatching {
                        val rawItem = provider.fetchItem(apiKey, itemId)
                        val rawAccounts = provider.fetchAccounts(apiKey, rawItem)
                        val item = resolveItemIdentity(rawItem, rawAccounts, existingItemOverrides[rawItem.itemId])
                        refreshedItemsById[itemId] = item
                        val itemAccounts = mutableListOf<OpenFinanceAccount>()
                        rawAccounts
                            .filter { it.type == OpenFinanceAccountType.BANK || it.type == OpenFinanceAccountType.CREDIT }
                            .forEach { rawAccount ->
                                val account = rawAccount.copy(institutionName = item.displayLabel)
                                val previous = existingById[account.id]
                                val mappedCardId =
                                    if (account.type == OpenFinanceAccountType.CREDIT) {
                                        val reusable =
                                            previous?.mappedCreditCardId
                                                ?.takeIf { it in activeCardIds && it !in claimedCardIds }
                                        val resolved =
                                            reusable ?: ensureCreditCardForAccount(account, activeCards, claimedCardIds)
                                        if (resolved != null) {
                                            claimedCardIds += resolved
                                            activeCardIds += resolved
                                        }
                                        resolved
                                    } else {
                                        null
                                    }
                                val enrichedAccount =
                                    account.copy(
                                        enabled = previous?.enabled ?: true,
                                        mappedCreditCardId = mappedCardId,
                                    )
                                itemAccounts += enrichedAccount
                                if (enrichedAccount.enabled && enrichedAccount.type == OpenFinanceAccountType.CREDIT) {
                                    runCatching { provider.fetchCreditBills(apiKey, enrichedAccount) }
                                        .onSuccess { bills ->
                                            refreshedBillsByAccountId[enrichedAccount.id] = bills
                                            syncCreditCardDaysFromBills(mappedCardId, bills, activeCards)
                                        }
                                        .onFailure { err ->
                                            AppLogger.w(
                                                TAG,
                                                "Credit bills refresh skipped for ${enrichedAccount.id}: ${err.message}",
                                            )
                                        }
                                }
                            }
                        refreshedAccountsByItemId[itemId] = itemAccounts
                        runCatching { provider.fetchInvestments(apiKey, item) }
                            .onSuccess { itemInvestments ->
                                successfulInvestmentItemIds += itemId
                                refreshedInvestments += itemInvestments.map { it.copy(institutionName = item.displayLabel) }
                            }
                            .onFailure { err ->
                                AppLogger.w(TAG, "Investments refresh skipped for $itemId: ${err.message}")
                            }
                    }.onFailure { err ->
                        AppLogger.w(TAG, "Item health/balance refresh skipped for $itemId: ${err.message}")
                    }
                }
                val resolvedItems =
                    config.itemIds.mapNotNull { id ->
                        refreshedItemsById[id] ?: current.items.firstOrNull { it.itemId == id }
                    }
                if (refreshedItemsById.isNotEmpty() || resolvedItems != current.items) {
                    persistItems(resolvedItems)
                }
                accounts =
                    config.itemIds.flatMap { id ->
                        refreshedAccountsByItemId[id] ?: current.accounts.filter { it.itemId == id }
                    }
                if (refreshedAccountsByItemId.isNotEmpty() || accounts != current.accounts) {
                    persistAccounts(accounts)
                }
                val validAccountIds = accounts.mapTo(mutableSetOf()) { it.id }
                val mergedBillsById = LinkedHashMap<String, OpenFinanceCreditBill>()
                current.creditBills
                    .filter { it.accountId in validAccountIds }
                    .forEach { bill -> mergedBillsById[bill.id] = bill }
                refreshedBillsByAccountId.values.forEach { bills ->
                    bills.forEach { bill ->
                        mergedBillsById[bill.id] = mergeCreditBillPreservingPayments(mergedBillsById[bill.id], bill)
                    }
                }
                var effectiveBills = mergedBillsById.values.sortedByDescending { it.dueDate }
                if (refreshedBillsByAccountId.isNotEmpty() || effectiveBills != current.creditBills) {
                    persistCreditBills(effectiveBills)
                }
                syncSavingsReservesFromOpenFinance(
                    accounts = accounts,
                    investments = refreshedInvestments,
                    syncedAt = now(),
                    successfulInvestmentItemIds = successfulInvestmentItemIds,
                    configuredItemIds = configuredItemIds,
                )

                val enabledAccounts = accounts.filter { it.enabled }
                if (enabledAccounts.isEmpty()) {
                    mutableState.update {
                        it.copy(
                            isSyncing = false,
                            items = resolvedItems,
                            accounts = accounts,
                            investments = refreshedInvestments,
                            creditBills = effectiveBills,
                        )
                    }
                    return@withLock true
                }

                val today = now().toLocalDateTime(TimeZone.currentSystemDefault()).date
                val baseFromDate =
                    if (fullHistory) {
                        null
                    } else {
                        computeLookbackStartDate(today, current.lastSyncedAtIso, config.lookbackDays)
                    }
                val creditMinLookback = today.minus(DatePeriod(days = CREDIT_INSTALLMENT_LOOKBACK_DAYS))
                val creditLookaheadTo = today.plus(DatePeriod(days = CREDIT_INSTALLMENT_LOOKAHEAD_DAYS))
                val bankLookaheadTo = today.plus(DatePeriod(days = BANK_SCHEDULED_LOOKAHEAD_DAYS))
                val rawTransactions =
                    enabledAccounts.flatMap { account ->
                        val accountFrom =
                            when {
                                fullHistory -> null
                                account.type == OpenFinanceAccountType.CREDIT ->
                                    if (baseFromDate == null || baseFromDate > creditMinLookback) creditMinLookback else baseFromDate
                                else -> baseFromDate
                            }
                        val accountTo =
                            if (account.type == OpenFinanceAccountType.CREDIT) {
                                creditLookaheadTo
                            } else {
                                bankLookaheadTo
                            }
                        provider.fetchTransactions(
                            apiKey = apiKey,
                            account = account,
                            fromDate = accountFrom,
                            toDate = accountTo,
                        )
                    }

                val alreadyImported = openFinanceRepository.listImportedExternalIds(provider.id).toMutableSet()
                val categories = ensureFallbackOutrosCategory()
                val cycleConfig = loadFinancialCycleConfig()
                val currentCycleMonth = FinancialCycle.cycleMonthForDate(today, cycleConfig)
                val accountsById = enabledAccounts.associateBy { it.id }
                val hasConnectedCredit = enabledAccounts.any { it.type == OpenFinanceAccountType.CREDIT }
                val enrichedBills =
                    enrichCreditBillsWithCardPaymentTransactions(
                        bills = effectiveBills,
                        transactions = rawTransactions,
                        hasConnectedCredit = hasConnectedCredit,
                    )
                if (enrichedBills != effectiveBills) {
                    effectiveBills = enrichedBills
                    persistCreditBills(effectiveBills)
                }
                val syncedAt = now()
                val syncedAtIso = syncedAt.toString()

                // Phase 1 cleanup (pre-import): purges legacy historical noise expenses/incomes and
                // backfills creditCardId when an existing ledger is present before review-item matching.
                val historicalCleanChanges =
                    runPreImportHistoricalLedgerCleanupIfNeeded(
                        accountsById = accountsById,
                        categories = categories,
                        hasConnectedCreditCard = hasConnectedCredit,
                        today = today,
                    )

                val monthsToCheck =
                    buildSet {
                        add(YearMonth.fromDate(today))
                        add(currentCycleMonth)
                        add(currentCycleMonth.plusMonths(1))
                        baseFromDate?.let { add(YearMonth.fromDate(it)) }
                        add(YearMonth.fromDate(creditMinLookback))
                        rawTransactions.forEach { tx ->
                            val ym = YearMonth.fromDate(tx.date)
                            add(ym)
                            add(ym.plusMonths(-1))
                            add(ym.plusMonths(1))
                            if (tx.accountType == OpenFinanceAccountType.CREDIT) {
                                add(ym.plusMonths(2))
                            }
                            add(FinancialCycle.cycleMonthForDate(tx.date, cycleConfig))
                        }
                    }
                val existingExpenses = monthsToCheck.flatMap { expenseRepository.byMonth(it) }
                val existingIncomes = monthsToCheck.flatMap { incomeRepository.byMonth(it) }
                val linkedManualInstallments =
                    linkManualInstallmentPlans(
                        rawTransactions = rawTransactions,
                        accountsById = accountsById,
                        creditBills = effectiveBills,
                        cycleConfig = cycleConfig,
                        syncedAtIso = syncedAtIso,
                    )
                val existingInstallments = installmentRepository?.list().orEmpty()
                val existingSubscriptions = subscriptionRepository?.list().orEmpty()

                val dueSchedules =
                    scheduleRepository?.let { repo ->
                        monthsToCheck.flatMap { ym ->
                            val (start, end) = monthBounds(ym)
                            repo.byDateRange(start, end)
                        }
                    }.orEmpty()
                val commitmentNamesByRefId =
                    buildMap {
                        existingSubscriptions.forEach { sub ->
                            put(sub.id, listOfNotNull(sub.name, sub.matchKeyword).joinToString(" "))
                        }
                        existingInstallments.forEach { put(it.id, it.name) }
                    }

                val existingPlanMetadata =
                    openFinanceRepository
                        .listAllEntityMetadata()
                        .filter { it.entityKind == OpenFinanceEntityKind.INSTALLMENT }
                        .associateBy { "${it.entityKind.name}:${it.entityId}" }

                // Backfill Pluggy metadata + creditCardId + bill-due occurredAt, remove stale future
                // bank debits & true internal transfers/noise, recover wrongly-removed external owner
                // salaries, and reclassify history.
                val importedTargets = openFinanceRepository.listImportedTargetsByProvider(provider.id)
                val cleanedOrReclassified =
                    historicalCleanChanges +
                        linkedManualInstallments +
                        backfillCleanAndReclassifyExisting(
                            rawTransactions = rawTransactions,
                            accountsById = accountsById,
                            creditBills = effectiveBills,
                            importedTargets = importedTargets,
                            alreadyImported = alreadyImported,
                            categories = categories,
                            hasConnectedCreditCard = hasConnectedCredit,
                            today = today,
                            cycleConfig = cycleConfig,
                            syncedAtIso = syncedAtIso,
                            existingInstallments = existingInstallments,
                            existingPlanMetadata = existingPlanMetadata,
                        )

                val refreshedExpenses =
                    if (cleanedOrReclassified > 0) {
                        monthsToCheck.flatMap { expenseRepository.byMonth(it) }
                    } else {
                        existingExpenses
                    }
                val refreshedIncomes =
                    if (cleanedOrReclassified > 0) {
                        monthsToCheck.flatMap { incomeRepository.byMonth(it) }
                    } else {
                        existingIncomes
                    }

                val upcomingScheduled =
                    OpenFinanceTransactionMapper.extractUpcomingScheduledDebits(
                        transactions = rawTransactions,
                        today = today,
                        hasConnectedCreditCard = hasConnectedCredit,
                    )
                val detectedInstallments =
                    OpenFinanceTransactionMapper.detectStructuredInstallments(
                        transactions = rawTransactions,
                        existingPlans = existingInstallments,
                        accountsById = accountsById,
                        fallbackCategoryId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories),
                        currentMonth = currentCycleMonth,
                        categories = categories,
                        creditBills = effectiveBills,
                        cycleConfig = cycleConfig,
                        existingPlanMetadata = existingPlanMetadata,
                    )
                val reviewItems =
                    buildReviewItemsWithRules(
                        transactions = rawTransactions,
                        accountsById = accountsById,
                        alreadyImportedExternalIds = alreadyImported,
                        existingExpenses = refreshedExpenses,
                        existingIncomes = refreshedIncomes,
                        categories = categories,
                        hasConnectedCreditCard = hasConnectedCredit,
                        dueScheduleItems = dueSchedules,
                        commitmentNamesByRefId = commitmentNamesByRefId,
                        today = today,
                        cycleConfig = cycleConfig,
                        creditBills = effectiveBills,
                        alreadyImportedTargetIds = importedTargets.values.mapTo(mutableSetOf()) { it.second },
                        existingInstallments = existingInstallments,
                        existingPlanMetadata = existingPlanMetadata,
                    )

                settingsRepository.setString(KEY_LAST_SYNCED_AT, syncedAtIso)

                if (config.autoImportWithoutReview) {
                    val summary = persistReviewItems(reviewItems, syncedAt, accountsById, cycleConfig)
                    val autoTrackedInstallments =
                        autoTrackDetectedInstallments(
                            candidates = detectedInstallments,
                            rawTransactions = rawTransactions,
                            accountsById = accountsById,
                            currentCycleMonth = currentCycleMonth,
                            cycleConfig = cycleConfig,
                            syncedAtIso = syncedAtIso,
                        )
                    val autoTrackedEssentialBills =
                        autoTrackEssentialNonCardBills(
                            rawTransactions = rawTransactions,
                            accountsById = accountsById,
                            existingSubscriptions = subscriptionRepository?.list().orEmpty(),
                            existingInstallments = installmentRepository?.list().orEmpty(),
                            categories = categories,
                            hasConnectedCreditCard = hasConnectedCredit,
                            today = today,
                            cycleConfig = cycleConfig,
                            syncedAt = syncedAt,
                        )
                    val postImportCleanChanges =
                        runPostImportCommitmentsCleanupIfNeeded(
                            rawTransactions = rawTransactions,
                            accountsById = accountsById,
                            creditBills = effectiveBills,
                            categories = categories,
                            hasConnectedCreditCard = hasConnectedCredit,
                            today = today,
                            cycleConfig = cycleConfig,
                            syncedAtIso = syncedAtIso,
                        )
                    val reconciledCommitments =
                        reconcileActiveCommitmentsAgainstLedger(
                            currentCycleMonth = currentCycleMonth,
                            cycleConfig = cycleConfig,
                            syncedAtIso = syncedAtIso,
                            accounts = accounts,
                            creditBills = effectiveBills,
                            today = today,
                        )
                    emitActivityNotificationsIfNeeded(
                        isIncrementalSync = !fullHistory && !previousLastSyncedAtIso.isNullOrBlank(),
                        reviewItems = reviewItems,
                        enabledAccounts = enabledAccounts,
                        accountsById = accountsById,
                        previousBankBalancesByAccountId = previousBankBalancesByAccountId,
                        today = today,
                    )
                    mutableState.update {
                        it.copy(
                            items = resolvedItems,
                            accounts = accounts,
                            investments = refreshedInvestments,
                            creditBills = effectiveBills,
                            upcomingScheduledDebits = upcomingScheduled,
                            detectedInstallments = emptyList(),
                            pendingReview = emptyList(),
                            isSyncing = false,
                            lastSyncedAtIso = syncedAtIso,
                            lastSummary = summary,
                            lastErrorCode = null,
                            lastErrorDetail = null,
                        )
                    }
                    if (
                        summary.importedExpenses + summary.importedIncomes > 0 ||
                        refreshedInvestments.isNotEmpty() ||
                        autoTrackedInstallments > 0 ||
                        autoTrackedEssentialBills > 0 ||
                        postImportCleanChanges > 0 ||
                        reconciledCommitments > 0 ||
                        cleanedOrReclassified > 0
                    ) {
                        mutableImportRevision.update { it + 1L }
                    }
                } else {
                    runPostImportCommitmentsCleanupIfNeeded(
                        rawTransactions = rawTransactions,
                        accountsById = accountsById,
                        creditBills = effectiveBills,
                        categories = categories,
                        hasConnectedCreditCard = hasConnectedCredit,
                        today = today,
                        cycleConfig = cycleConfig,
                        syncedAtIso = syncedAtIso,
                    )
                    mutableState.update {
                        it.copy(
                            items = resolvedItems,
                            accounts = accounts,
                            investments = refreshedInvestments,
                            creditBills = effectiveBills,
                            upcomingScheduledDebits = upcomingScheduled,
                            detectedInstallments = detectedInstallments,
                            pendingReview = reviewItems,
                            isSyncing = false,
                            lastSyncedAtIso = syncedAtIso,
                            lastErrorCode = null,
                            lastErrorDetail = null,
                        )
                    }
                }
                true
            } catch (error: OpenFinanceProviderException) {
                if (error.code == OpenFinanceErrorCode.INVALID_CREDENTIALS) {
                    cachedApiKey = null
                    cachedApiKeyExpiresAtEpochSeconds = 0L
                }
                AppLogger.e(TAG, "Open Finance sync failed (${error.code})", error)
                mutableState.update {
                    it.copy(
                        isSyncing = false,
                        lastErrorCode = if (silent) it.lastErrorCode else error.code,
                        lastErrorDetail = if (silent) it.lastErrorDetail else error.message,
                    )
                }
                false
            } catch (error: Throwable) {
                AppLogger.e(TAG, "Open Finance sync unexpected failure", error)
                mutableState.update {
                    it.copy(
                        isSyncing = false,
                        lastErrorCode = if (silent) it.lastErrorCode else OpenFinanceErrorCode.NETWORK,
                        lastErrorDetail = if (silent) it.lastErrorDetail else error.message,
                    )
                }
                false
            }
        }

    override fun toggleReviewItem(externalId: String) {
        mutableState.update { current ->
            current.copy(
                pendingReview =
                    current.pendingReview.map { item ->
                        if (item.transaction.externalId == externalId) item.copy(selected = !item.selected) else item
                    },
            )
        }
    }

    override fun setAllReviewItemsSelected(selected: Boolean) {
        mutableState.update { current ->
            current.copy(pendingReview = current.pendingReview.map { it.copy(selected = selected) })
        }
    }

    override fun updateReviewItemCategory(
        externalId: String,
        categoryId: String,
    ) {
        mutableState.update { current ->
            current.copy(
                pendingReview =
                    current.pendingReview.map { item ->
                        if (item.transaction.externalId == externalId) item.copy(categoryId = categoryId) else item
                    },
            )
        }
    }

    override fun updateReviewItemPaymentMethod(
        externalId: String,
        method: PaymentMethod,
        creditCardId: String?,
    ) {
        mutableState.update { current ->
            current.copy(
                pendingReview =
                    current.pendingReview.map { item ->
                        if (item.transaction.externalId == externalId) {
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

    override suspend fun importSelectedReviewItems(): Boolean =
        mutex.withLock {
            val items = mutableState.value.pendingReview
            if (items.isEmpty()) return@withLock false
            val importedAt = now()
            val accountsById = mutableState.value.accounts.associateBy { it.id }
            val cycleConfig = loadFinancialCycleConfig()
            val summary = persistReviewItems(items, importedAt, accountsById, cycleConfig)
            mutableState.update {
                it.copy(
                    pendingReview = emptyList(),
                    lastSummary = summary,
                )
            }
            if (summary.importedExpenses + summary.importedIncomes > 0) {
                mutableImportRevision.update { it + 1L }
                true
            } else {
                false
            }
        }

    override fun dismissPendingReview() {
        mutableState.update { it.copy(pendingReview = emptyList()) }
    }

    private suspend fun persistReviewItems(
        items: List<OpenFinanceReviewItem>,
        importedAt: Instant,
        accountsById: Map<String, OpenFinanceAccount> = emptyMap(),
        cycleConfig: FinancialCycleConfig = FinancialCycleConfig(),
    ): OpenFinanceSyncSummary {
        val fallbackCategoryId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categoryRepository.list())
        var importedExpenses = 0
        var importedIncomes = 0
        var skippedDuplicates = 0
        var skippedNoise = 0
        var skippedTransfers = 0
        var reconciledCommitments = 0

        items.forEach { item ->
            if (!item.selected) {
                when {
                    item.isInternalTransfer -> skippedTransfers++
                    item.isPossibleDuplicate -> skippedDuplicates++
                    item.isInvoiceNoise -> skippedNoise++
                }
                return@forEach
            }
            val tx = item.transaction
            val account = accountsById[tx.accountId]
            when (item.kind) {
                StatementRowKind.EXPENSE -> {
                    val categoryId = item.categoryId ?: fallbackCategoryId ?: return@forEach
                    val expenseId = idFactory("exp")
                    val scheduleId = item.matchedScheduleItemId
                    expenseRepository.upsert(
                        Expense(
                            id = expenseId,
                            occurredAt = tx.date,
                            amountCents = tx.amountCents,
                            categoryId = categoryId,
                            note = tx.description,
                            merchant = tx.merchantName ?: tx.description,
                            paymentMethod = item.paymentMethod,
                            recurrenceType = RecurrenceType.ONE_TIME,
                            createdAt = importedAt,
                            scheduleItemId = scheduleId,
                            creditCardId = item.creditCardId.takeIf { item.paymentMethod == PaymentMethod.CREDIT },
                        ),
                    )
                    if (scheduleId != null) {
                        scheduleRepository?.markStatus(scheduleId, ScheduleStatus.PAID, importedAt.toString())
                        reconciledCommitments++
                    }
                    openFinanceRepository.recordImportedTransaction(
                        externalId = tx.externalId,
                        provider = provider.id,
                        accountId = tx.accountId,
                        targetKind = "EXPENSE",
                        targetId = expenseId,
                        importedAt = importedAt,
                    )
                    val installmentStartMonth =
                        if (tx.installmentNumber != null && tx.totalInstallments != null && tx.totalInstallments >= 2) {
                            FinancialCycle.cycleMonthForDate(tx.date, cycleConfig).plusMonths(-(tx.installmentNumber - 1))
                        } else {
                            null
                        }
                    openFinanceRepository.upsertEntityMetadata(
                        tx.toEntityMetadata(
                            kind = OpenFinanceEntityKind.EXPENSE,
                            entityId = expenseId,
                            account = account,
                            syncedAtIso = importedAt.toString(),
                            startYearMonth = installmentStartMonth,
                        ),
                    )
                    importedExpenses++
                }
                StatementRowKind.INCOME, StatementRowKind.REFUND -> {
                    val incomeId = idFactory("inc")
                    incomeRepository.upsert(
                        IncomeEntry(
                            id = incomeId,
                            receivedAt = tx.date,
                            amountCents = tx.amountCents,
                            description = tx.description,
                            kind = if (item.kind == StatementRowKind.REFUND) IncomeKind.REFUND else IncomeKind.INCOME,
                            createdAt = importedAt,
                        ),
                    )
                    openFinanceRepository.recordImportedTransaction(
                        externalId = tx.externalId,
                        provider = provider.id,
                        accountId = tx.accountId,
                        targetKind = "INCOME",
                        targetId = incomeId,
                        importedAt = importedAt,
                    )
                    openFinanceRepository.upsertEntityMetadata(
                        tx.toEntityMetadata(
                            kind = OpenFinanceEntityKind.INCOME,
                            entityId = incomeId,
                            account = account,
                            syncedAtIso = importedAt.toString(),
                        ),
                    )
                    importedIncomes++
                }
            }
        }

        return OpenFinanceSyncSummary(
            importedExpenses = importedExpenses,
            importedIncomes = importedIncomes,
            skippedDuplicates = skippedDuplicates,
            skippedNoise = skippedNoise,
            skippedInternalTransfers = skippedTransfers,
            reconciledCommitments = reconciledCommitments,
            syncedAtIso = importedAt.toString(),
        )
    }

    private suspend fun ensureFallbackOutrosCategory(): List<Category> {
        val existing = categoryRepository.list()
        if (existing.isEmpty() || BrazilianMerchantBrain.hasDedicatedFallbackCategory(existing)) {
            return existing
        }
        val outros =
            Category(
                id = "cat_outros",
                name = "Outros",
                type = CategoryType.VARIABLE,
            )
        runCatching { categoryRepository.upsert(outros) }
        return categoryRepository.list()
    }

    private suspend fun loadFinancialCycleConfig(): FinancialCycleConfig {
        val mode = BudgetCycleMode.fromId(settingsRepository.getString(StoreSavingsActions.KEY_CYCLE_MODE))
        val customDay = settingsRepository.getString(StoreSavingsActions.KEY_CYCLE_CUSTOM_DAY)?.toIntOrNull() ?: 1
        return FinancialCycleConfig(mode = mode, customDay = customDay)
    }

    private suspend fun runPreImportHistoricalLedgerCleanupIfNeeded(
        accountsById: Map<String, OpenFinanceAccount>,
        categories: List<Category>,
        hasConnectedCreditCard: Boolean,
        today: LocalDate,
    ): Int {
        if (settingsRepository.getString(KEY_CLEANUP_VERSION) == CURRENT_CLEANUP_VERSION) return 0
        var changes = 0
        val importedRecords = openFinanceRepository.listImportedRecordsByProvider(provider.id)
        val importedExpenseAccountById =
            importedRecords
                .filter { it.targetKind == "EXPENSE" }
                .associate { it.targetId to it.accountId }
        val importedIncomeIds =
            importedRecords
                .filter { it.targetKind == "INCOME" }
                .mapTo(mutableSetOf()) { it.targetId }
        val metadataByKey =
            openFinanceRepository.listAllEntityMetadata()
                .associateBy { "${it.entityKind.name}:${it.entityId}" }
        val firstCatId = categories.firstOrNull()?.id
        val fallbackCatId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)

        // 1. Clean historical Open Finance noise expenses, backfill creditCardId, and fix misclassified items
        val allExpenses = expenseRepository.listAll()
        val subsById = subscriptionRepository?.list().orEmpty().associateBy { it.id }
        val instById = installmentRepository?.list().orEmpty().associateBy { it.id }
        allExpenses.forEach { exp ->
            val isOpenFinanceImported = exp.id in importedExpenseAccountById
            if (isOpenFinanceImported && OpenFinanceTransactionMapper.isHistoricalNoiseExpense(exp, hasConnectedCreditCard)) {
                runCatching { expenseRepository.delete(exp.id) }
                changes++
                return@forEach
            }

            var updated = exp
            var dirty = false

            // Sync creditCardId from open_finance_imported_tx.account_id (fixes legacy collided cards too)
            if (updated.paymentMethod == PaymentMethod.CREDIT) {
                val mappedCard = importedExpenseAccountById[updated.id]?.let { accountsById[it]?.mappedCreditCardId }
                if (mappedCard != null && mappedCard != updated.creditCardId) {
                    updated = updated.copy(creditCardId = mappedCard)
                    dirty = true
                }
            }

            // Fix legacy "Pagamento agendado" expenses marked paid manually before commitment name preservation
            val scheduleId = updated.scheduleItemId
            if (scheduleId != null && updated.note == "Pagamento agendado" && updated.merchant == null) {
                val sched = scheduleRepository?.findById(scheduleId)
                val commitmentName =
                    when (sched?.kind) {
                        ScheduleKind.SUBSCRIPTION -> subsById[sched.refId]?.name
                        ScheduleKind.INSTALLMENT -> instById[sched.refId]?.name
                        ScheduleKind.PLANNED -> plannedExpenseRepository?.findById(sched.refId)?.name
                        null -> null
                    }
                if (!commitmentName.isNullOrBlank()) {
                    updated =
                        updated.copy(
                            note = commitmentName,
                            merchant = commitmentName,
                            occurredAt = if (updated.occurredAt > today) today else updated.occurredAt,
                        )
                    dirty = true
                }
            }

            // Reclassify historical expenses stuck in fallback/first category or misclassified gas stations
            val meta = metadataByKey["${OpenFinanceEntityKind.EXPENSE.name}:${updated.id}"]
            val desc = updated.displayDescription().orEmpty()
            val isGasMisclassified =
                BrazilianMerchantBrain.isFuelMerchant(
                    description = desc,
                    businessName = meta?.merchantBusinessName,
                    counterpartyName = meta?.counterpartyName,
                    cnae = meta?.merchantCnae,
                )
            if (isOpenFinanceImported && (updated.categoryId == firstCatId || updated.categoryId == fallbackCatId || isGasMisclassified)) {
                val resolvedCat =
                    BrazilianMerchantBrain.resolveBestCategoryId(
                        description = "${meta?.descriptionRaw ?: desc} $desc",
                        merchantName = meta?.merchantName,
                        businessName = meta?.merchantBusinessName,
                        counterpartyName = meta?.counterpartyName,
                        cnae = meta?.merchantCnae,
                        providerCategory = meta?.providerCategory,
                        categories = categories,
                        payeeMcc = meta?.payeeMcc,
                    )
                if (resolvedCat != null && resolvedCat != updated.categoryId) {
                    updated = updated.copy(categoryId = resolvedCat)
                    dirty = true
                }
            }

            if (dirty) {
                runCatching { expenseRepository.upsert(updated) }
                changes++
            }
        }

        // 2. Clean historical Open Finance noise incomes (piggy-bank sweeps, RDB redemptions,
        //    card bill boletos, and micro installment rounding adjustments like AJUSTE CRED PARC).
        incomeRepository.listAll().forEach { inc ->
            if (inc.id in importedIncomeIds && OpenFinanceTransactionMapper.isHistoricalNoiseIncome(inc)) {
                runCatching { incomeRepository.delete(inc.id) }
                changes++
            }
        }
        return changes
    }

    /**
     * Phase 2 cleanup (post-import): runs AFTER expenses have been persisted so even after a full
     * ledger rebuild it has the complete imported history to:
     * 1. Deactivate false-positive auto-tracked subscriptions (fuel, invoice noise, duplicate
     *    canonical merchants, and single-cycle bank Pix bills).
     * 2. Realign active Open Finance [InstallmentPlan]s to rule-1A bill-due cycles.
     * 3. Categorize installments stuck in fallback and mark all past-cycle DUE schedules PAID.
     */
    private suspend fun runPostImportCommitmentsCleanupIfNeeded(
        rawTransactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        creditBills: List<OpenFinanceCreditBill>,
        categories: List<Category>,
        hasConnectedCreditCard: Boolean,
        today: LocalDate,
        cycleConfig: FinancialCycleConfig,
        syncedAtIso: String,
    ): Int {
        if (settingsRepository.getString(KEY_CLEANUP_VERSION) == CURRENT_CLEANUP_VERSION) return 0
        var changes = 0
        val importedRecords = openFinanceRepository.listImportedRecordsByProvider(provider.id)
        val importedExpenseIds =
            importedRecords
                .filter { it.targetKind == "EXPENSE" }
                .mapTo(mutableSetOf()) { it.targetId }
        val metadataByKey =
            openFinanceRepository.listAllEntityMetadata()
                .associateBy { "${it.entityKind.name}:${it.entityId}" }
        val firstCatId = categories.firstOrNull()?.id
        val fallbackCatId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)
        val cleanedExpenses = expenseRepository.listAll()
        val currentCycle = FinancialCycle.cycleMonthForDate(today, cycleConfig)

        // 1. Deactivate false-positive auto-tracked subscriptions (fuel, invoice payments,
        //    duplicate canonical merchants, and single-cycle auto-created bank bills).
        val activeSubs = subscriptionRepository?.listActive().orEmpty()
        val subCycleCounts =
            activeSubs.associate { sub ->
                val searchText = listOfNotNull(sub.name, sub.matchKeyword).joinToString(" ")
                val canonicalKey = MerchantCleaner.canonicalMerchantKey(sub.matchKeyword ?: sub.name)
                val cycles =
                    cleanedExpenses
                        .filter { exp ->
                            exp.id in importedExpenseIds &&
                                exp.paymentMethod != PaymentMethod.CREDIT &&
                                FinancialAnalytics.matchesCanonicalOrNormalized(
                                    exp.displayDescription().orEmpty(),
                                    searchText,
                                    canonicalKey,
                                )
                        }
                        .map { FinancialCycle.cycleMonthForDate(it.occurredAt, cycleConfig) }
                        .distinct()
                        .size
                sub.id to cycles
            }
        val seenCanonicalSubKeys = mutableSetOf<String>()
        val keptActiveSubs = mutableListOf<Subscription>()
        activeSubs
            .sortedWith(
                compareByDescending<Subscription> { sub ->
                    // Put user-renamed custom subscriptions (which don't match raw bank text yet)
                    // ahead of auto-recreated raw bank names so deduplication keeps the user's title
                    // and transfers the bank's matchKeyword to it.
                    if ((subCycleCounts[sub.id] ?: 0) == 0) 1 else 0
                }
                    .thenByDescending { subCycleCounts[it.id] ?: 0 }
                    .thenBy { it.name.startsWith("Pagamento ", ignoreCase = true) }
                    .thenByDescending { it.amountCents }
                    .thenByDescending { it.startYearMonth.year * 100 + it.startYearMonth.month },
            )
            .forEach { sub ->
                val canonicalKey = MerchantCleaner.canonicalMerchantKey(sub.name)
                val keywordCanonical = sub.matchKeyword?.let(MerchantCleaner::canonicalMerchantKey).orEmpty()
                val isFuel = BrazilianMerchantBrain.isFuelMerchant(sub.name)
                val isInvoice =
                    OpenFinanceTransactionMapper.isHistoricalNoiseExpense(
                        expense =
                            Expense(
                                id = sub.id,
                                occurredAt = today,
                                amountCents = sub.amountCents,
                                categoryId = sub.categoryId,
                                note = sub.name,
                                merchant = sub.name,
                                paymentMethod = PaymentMethod.TRANSFER,
                                recurrenceType = RecurrenceType.ONE_TIME,
                                createdAt = now(),
                            ),
                        hasConnectedCreditCard = hasConnectedCreditCard,
                    )
                val isDuplicateCanonical =
                    (canonicalKey.length >= 3 && canonicalKey in seenCanonicalSubKeys) ||
                        (keywordCanonical.length >= 3 && keywordCanonical in seenCanonicalSubKeys)
                val matchingImportedCycles = subCycleCounts[sub.id] ?: 0
                // Detect auto-recreated bank bills that duplicate a user-renamed subscription
                // (e.g. "Renascer Administradora" matching imported bank cycles vs user-renamed
                // "Aluguel (Pais)" with same category, identical amount within 1%, and day ±3).
                val renamedDuplicateTarget =
                    if (!isDuplicateCanonical && matchingImportedCycles >= 2) {
                        val tol = maxOf(100L, sub.amountCents / 100L)
                        keptActiveSubs.firstOrNull { kept ->
                            (subCycleCounts[kept.id] ?: 0) == 0 &&
                                kept.categoryId == sub.categoryId &&
                                abs(kept.amountCents - sub.amountCents) <= tol &&
                                abs(kept.billingDay - sub.billingDay) <= 3
                        }
                    } else {
                        null
                    }
                val isSingleCycleAutoSub =
                    matchingImportedCycles == 1 &&
                        (
                            sub.startYearMonth < currentCycle ||
                                sub.name.startsWith("Pix • ") ||
                                sub.name.startsWith("Pagamento ", ignoreCase = true)
                        )
                if (isFuel || isInvoice || isDuplicateCanonical || renamedDuplicateTarget != null || isSingleCycleAutoSub) {
                    runCatching {
                        if (renamedDuplicateTarget != null && renamedDuplicateTarget.matchKeyword.isNullOrBlank()) {
                            subscriptionRepository?.upsert(
                                renamedDuplicateTarget.copy(matchKeyword = sub.matchKeyword ?: sub.name),
                            )
                        }
                        subscriptionRepository?.deactivate(sub.id)
                        scheduleRepository?.deleteByRefAndKindFromDate(
                            refId = sub.id,
                            kind = ScheduleKind.SUBSCRIPTION,
                            fromDateInclusive = LocalDate(1900, 1, 1),
                        )
                    }
                    changes++
                } else {
                    if (canonicalKey.length >= 3) seenCanonicalSubKeys.add(canonicalKey)
                    if (keywordCanonical.length >= 3) seenCanonicalSubKeys.add(keywordCanonical)
                    keptActiveSubs.add(sub)
                }
            }

        // 2. Realign active Open Finance InstallmentPlans from legacy purchase-date months to 1A bill-due cycles
        changes +=
            realignActiveInstallmentsToBillDueCycles(
                rawTransactions = rawTransactions,
                accountsById = accountsById,
                creditBills = creditBills,
                currentCycleMonth = currentCycle,
                cycleConfig = cycleConfig,
                syncedAtIso = syncedAtIso,
            )

        // 2b. Deduplicate active installment plans using structured metadata identity FIRST
        //     (`installmentGroupKey`, `purchaseDate + totalInstallments`, `ANNUAL_FEE`) and
        //     stripped-glued-suffix name overlap as legacy fallback (e.g. `Diferenci01/12` vs `02/12`,
        //     `Magazine Luiza 13401/21` vs `134802/21`, or centavo rounding on 1/N vs 2/N).
        val refreshedMetaByKey =
            openFinanceRepository.listAllEntityMetadata()
                .associateBy { "${it.entityKind.name}:${it.entityId}" }
        val keptInstallments = mutableListOf<InstallmentPlan>()
        installmentRepository?.listActive().orEmpty()
            .sortedBy { it.monthlyAmountCents }
            .forEach { plan ->
                val planMeta = refreshedMetaByKey["${OpenFinanceEntityKind.INSTALLMENT.name}:${plan.id}"]
                val strippedPlanName =
                    OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                        raw = plan.name,
                        installmentNumber = planMeta?.installmentNumber,
                        totalInstallments = plan.totalInstallments,
                    )
                val normName = normalizeTransactionText(strippedPlanName)
                val tol = maxOf(200L, (plan.monthlyAmountCents * 2L) / 100L)
                val isDuplicate =
                    keptInstallments.any { kept ->
                        if (kept.totalInstallments != plan.totalInstallments) return@any false
                        if (abs(kept.monthlyAmountCents - plan.monthlyAmountCents) > tol) return@any false
                        val keptMeta = refreshedMetaByKey["${OpenFinanceEntityKind.INSTALLMENT.name}:${kept.id}"]
                        val groupKeyMatch =
                            !planMeta?.installmentGroupKey.isNullOrBlank() &&
                                planMeta.installmentGroupKey == keptMeta?.installmentGroupKey
                        val sameCard =
                            planMeta?.cardLastDigits.isNullOrBlank() ||
                                keptMeta?.cardLastDigits.isNullOrBlank() ||
                                planMeta.cardLastDigits == keptMeta.cardLastDigits
                        val purchaseDateMatch =
                            sameCard &&
                                planMeta?.purchaseDate != null &&
                                planMeta.purchaseDate == keptMeta?.purchaseDate &&
                                !planMeta.feeType.equals("ANNUAL_FEE", ignoreCase = true)
                        val startDelta =
                            abs(
                                (kept.startYearMonth.year * 12 + kept.startYearMonth.month) -
                                    (plan.startYearMonth.year * 12 + plan.startYearMonth.month),
                            )
                        val annualFeeMatch =
                            sameCard &&
                                startDelta <= 1 &&
                                planMeta?.feeType.equals("ANNUAL_FEE", ignoreCase = true) &&
                                keptMeta?.feeType.equals("ANNUAL_FEE", ignoreCase = true)
                        val keptStripped =
                            OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                                raw = kept.name,
                                installmentNumber = keptMeta?.installmentNumber,
                                totalInstallments = kept.totalInstallments,
                            )
                        val keptNorm = normalizeTransactionText(keptStripped)
                        val nameOverlap =
                            keptNorm == normName ||
                                (
                                    keptNorm.length >= 4 &&
                                        normName.length >= 4 &&
                                        (keptNorm.contains(normName) || normName.contains(keptNorm))
                                )
                        groupKeyMatch || purchaseDateMatch || annualFeeMatch || (nameOverlap && startDelta <= 1)
                    }
                if (isDuplicate) {
                    runCatching {
                        installmentRepository?.deactivate(plan.id)
                        scheduleRepository?.deleteByRefAndKindFromDate(
                            refId = plan.id,
                            kind = ScheduleKind.INSTALLMENT,
                            fromDateInclusive = LocalDate(1900, 1, 1),
                        )
                    }
                    changes++
                } else {
                    if (strippedPlanName.isNotBlank() && strippedPlanName != plan.name) {
                        runCatching { installmentRepository?.upsert(plan.copy(name = strippedPlanName)) }
                        changes++
                    }
                    keptInstallments += plan.copy(name = strippedPlanName.ifBlank { plan.name })
                }
            }

        // 3. Mark all past-cycle (< currentCycle) DUE schedule items PAID so historical months never
        //    inflate Commitments after a rebuild or upgrade, and purge any orphan DUE rows belonging
        //    to deactivated or shifted plans.
        runCatching { scheduleRepository?.deleteOrphanDue() }
        val pastHorizonStart = LocalDate(currentCycle.year - 2, 1, 1)
        val currentCycleMonthStart = FinancialCycle.bounds(currentCycle, cycleConfig).first
        scheduleRepository?.byDateRange(pastHorizonStart, currentCycleMonthStart.minus(DatePeriod(days = 1)))
            ?.filter { it.status == ScheduleStatus.DUE }
            ?.forEach { pastSched ->
                runCatching { scheduleRepository?.markStatus(pastSched.id, ScheduleStatus.PAID, syncedAtIso) }
                changes++
            }

        // 4. Categorize active auto-tracked InstallmentPlans stuck in fallback Outros or rescued by MCC
        installmentRepository?.listActive().orEmpty().forEach { plan ->
            val meta = refreshedMetaByKey["${OpenFinanceEntityKind.INSTALLMENT.name}:${plan.id}"]
            val mccCat = BrazilianMerchantBrain.suggestCategoryByMcc(meta?.payeeMcc, categories)
            if (plan.categoryId == fallbackCatId || plan.categoryId == firstCatId || (mccCat != null && mccCat != plan.categoryId)) {
                val resolvedCat =
                    BrazilianMerchantBrain.resolveBestCategoryId(
                        description = "${meta?.descriptionRaw ?: plan.name} ${plan.name}",
                        merchantName = meta?.merchantName,
                        businessName = meta?.merchantBusinessName,
                        counterpartyName = meta?.counterpartyName,
                        cnae = meta?.merchantCnae,
                        providerCategory = meta?.providerCategory,
                        categories = categories,
                        payeeMcc = meta?.payeeMcc,
                    )
                if (resolvedCat != null && resolvedCat != plan.categoryId) {
                    runCatching {
                        installmentRepository?.upsert(plan.copy(categoryId = resolvedCat))
                        val (startD, _) = monthBounds(plan.startYearMonth)
                        val (_, endD) = monthBounds(plan.endYearMonth)
                        scheduleRepository?.byDateRange(startD, endD)
                            ?.filter { it.refId == plan.id && it.kind == ScheduleKind.INSTALLMENT && it.status == ScheduleStatus.DUE }
                            ?.forEach { sched ->
                                scheduleRepository.upsert(sched.copy(categoryId = resolvedCat))
                            }
                    }
                    changes++
                }
            }
        }

        // 5. Repair legacy truncated synced income/refund titles (e.g. "Estorno de" -> "Estorno de pagamento")
        val importedIncomeIds =
            importedRecords
                .filter { it.targetKind == "INCOME" }
                .mapTo(mutableSetOf()) { it.targetId }
        incomeRepository.listAll().forEach { inc ->
            if (inc.id !in importedIncomeIds) return@forEach
            val currentDesc = inc.description.trim()
            if (!TRUNCATED_TRAILING_PREPOSITION_REGEX.containsMatchIn(currentDesc)) return@forEach
            val meta = metadataByKey["${OpenFinanceEntityKind.INCOME.name}:${inc.id}"] ?: return@forEach
            val rawDesc = meta.descriptionRaw?.takeIf(String::isNotBlank) ?: return@forEach
            val repaired =
                MerchantCleaner.cleanDisplayTitle(
                    rawDescription = rawDesc,
                    merchantName = meta.merchantName,
                    counterpartyName = meta.counterpartyName,
                    merchantBusinessName = meta.merchantBusinessName,
                )
            if (repaired.isNotBlank() && repaired != currentDesc && repaired.length > currentDesc.length) {
                runCatching { incomeRepository.upsert(inc.copy(description = repaired)) }
                changes++
            }
        }

        settingsRepository.setString(KEY_CLEANUP_VERSION, CURRENT_CLEANUP_VERSION)
        return changes
    }

    /**
     * Gives user-typed installment plans the Open Finance identity of the bank purchase they
     * describe, so every later matching step recognizes them. When the purchase was already
     * auto-tracked as a separate plan, the user's plan wins and the auto-tracked one is retired.
     */
    private suspend fun linkManualInstallmentPlans(
        rawTransactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        creditBills: List<OpenFinanceCreditBill>,
        cycleConfig: FinancialCycleConfig,
        syncedAtIso: String,
    ): Int {
        val instRepo = installmentRepository ?: return 0
        val planMetaById =
            openFinanceRepository
                .listAllEntityMetadata()
                .filter { it.entityKind == OpenFinanceEntityKind.INSTALLMENT }
                .associateBy { it.entityId }
        val (trackedPlans, unlinkedPlans) = instRepo.listActive().partition { it.id in planMetaById }
        val manualPlans = unlinkedPlans.filter { it.creditCardId != null }
        if (manualPlans.isEmpty()) return 0

        val connectedCardIds = accountsById.values.mapNotNull { it.mappedCreditCardId }.distinct()
        val purchases =
            trackedPlans
                .mapNotNull { plan ->
                    val meta = planMetaById.getValue(plan.id)
                    // Plans tracked before card linking existed only carry the card in their group key.
                    val cardId =
                        plan.creditCardId
                            ?: connectedCardIds.firstOrNull { candidateCardId ->
                                meta.installmentGroupKey != null &&
                                    meta.installmentGroupKey ==
                                    OpenFinanceTransactionMapper.buildInstallmentGroupKey(
                                        cardScope = candidateCardId,
                                        purchaseDate = meta.purchaseDate,
                                        totalInstallments = plan.totalInstallments,
                                        feeType = meta.feeType,
                                        startYearMonth = plan.startYearMonth,
                                    )
                            }
                    BankInstallmentPurchase(
                        creditCardId = cardId ?: return@mapNotNull null,
                        totalInstallments = plan.totalInstallments,
                        monthlyAmountCents = plan.monthlyAmountCents,
                        startYearMonth = plan.startYearMonth,
                        metadata = meta,
                        trackedPlanId = plan.id,
                    )
                }.toMutableList()
        val billsByAccount = creditBills.groupBy { it.accountId }
        val forecastOffsetByAccount =
            OpenFinanceTransactionMapper.calibrateForecastOffsetsByAccount(rawTransactions, billsByAccount)
        rawTransactions
            .filter {
                it.accountType == OpenFinanceAccountType.CREDIT &&
                    it.direction == OpenFinanceDirection.DEBIT &&
                    it.amountCents > 0L
            }
            .sortedByDescending { it.installmentNumber ?: 0 }
            .forEach { tx ->
                val number = tx.installmentNumber ?: return@forEach
                val total = tx.totalInstallments ?: return@forEach
                if (total < 2 || number !in 1..total) return@forEach
                val account = accountsById[tx.accountId] ?: return@forEach
                val cardId = account.mappedCreditCardId ?: return@forEach
                val billDueDate =
                    OpenFinanceTransactionMapper.resolveCreditCardBillDueDate(
                        tx = tx,
                        account = account,
                        accountBills = billsByAccount[tx.accountId].orEmpty(),
                        forecastToDueMonthOffset = forecastOffsetByAccount[tx.accountId] ?: 0,
                    )
                val startMonth = FinancialCycle.cycleMonthForDate(billDueDate, cycleConfig).plusMonths(-(number - 1))
                val metadata =
                    tx.toEntityMetadata(
                        kind = OpenFinanceEntityKind.INSTALLMENT,
                        entityId = "",
                        account = account,
                        syncedAtIso = syncedAtIso,
                        startYearMonth = startMonth,
                    )
                val groupKey = metadata.installmentGroupKey ?: return@forEach
                val alreadyListed =
                    purchases.any {
                        it.metadata.installmentGroupKey == groupKey &&
                            abs(it.monthlyAmountCents - tx.amountCents) <= maxOf(200L, (tx.amountCents * 2L) / 100L)
                    }
                if (alreadyListed) return@forEach
                purchases +=
                    BankInstallmentPurchase(
                        creditCardId = cardId,
                        totalInstallments = total,
                        monthlyAmountCents = tx.amountCents,
                        startYearMonth = startMonth,
                        metadata = metadata,
                    )
            }

        val links = ManualInstallmentLinker.link(manualPlans, purchases)
        links.forEach { (manualPlan, purchase) ->
            openFinanceRepository.upsertEntityMetadata(
                purchase.metadata.copy(entityId = manualPlan.id, syncedAtIso = syncedAtIso),
            )
            purchase.trackedPlanId?.let { trackedPlanId ->
                instRepo.deactivate(trackedPlanId)
                scheduleRepository?.deleteByRefAndKindFromDate(
                    refId = trackedPlanId,
                    kind = ScheduleKind.INSTALLMENT,
                    fromDateInclusive = LocalDate(1900, 1, 1),
                )
            }
        }
        return links.size
    }

    private suspend fun realignActiveInstallmentsToBillDueCycles(
        rawTransactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        creditBills: List<OpenFinanceCreditBill>,
        currentCycleMonth: YearMonth,
        cycleConfig: FinancialCycleConfig,
        syncedAtIso: String,
    ): Int {
        val instRepo = installmentRepository ?: return 0
        val useCase = createInstallmentPlanUseCase ?: return 0
        val creditTxs =
            rawTransactions
                .filter {
                    it.accountType == OpenFinanceAccountType.CREDIT &&
                        it.direction == OpenFinanceDirection.DEBIT &&
                        it.amountCents > 0L
                }
                .sortedByDescending { it.date }
        if (creditTxs.isEmpty()) return 0
        val billsByAccount = creditBills.groupBy { it.accountId }
        val forecastOffsetByAccount =
            OpenFinanceTransactionMapper.calibrateForecastOffsetsByAccount(rawTransactions, billsByAccount)
        val planMetaById =
            openFinanceRepository
                .listAllEntityMetadata()
                .filter { it.entityKind == OpenFinanceEntityKind.INSTALLMENT }
                .associateBy { it.entityId }
        var realigned = 0

        instRepo.listActive().forEach { plan ->
            val planMeta = planMetaById[plan.id]
            val cleanPlanName =
                OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                    raw = plan.name,
                    installmentNumber = planMeta?.installmentNumber,
                    totalInstallments = plan.totalInstallments,
                ).ifBlank { plan.name }
            val planCanonical = MerchantCleaner.canonicalMerchantKey(cleanPlanName)
            val amountTol = maxOf(200L, (plan.monthlyAmountCents * 2L) / 100L)
            // Pick the highest installment number (breaking ties by latest date) so prepaid/anticipated
            // final installments (e.g. 12/12 posted earlier than 9/12) never resurrect a finished plan.
            val matching =
                creditTxs
                    .mapNotNull { tx ->
                        val rawDesc = OpenFinanceTransactionMapper.formatDisplayDescription(tx)
                        val parsed =
                            if (tx.installmentNumber != null && tx.totalInstallments != null) {
                                tx.installmentNumber to tx.totalInstallments
                            } else {
                                OpenFinanceTransactionMapper.parseInstallmentFraction(tx.descriptionRaw ?: rawDesc)
                                    ?: OpenFinanceTransactionMapper.parseInstallmentFraction(rawDesc)
                            } ?: return@mapNotNull null
                        val (num, total) = parsed
                        if (total != plan.totalInstallments || num < 1 || num > total) return@mapNotNull null
                        if (abs(tx.amountCents - plan.monthlyAmountCents) > amountTol) return@mapNotNull null
                        val account = accountsById[tx.accountId]
                        val txBillDue =
                            OpenFinanceTransactionMapper.resolveCreditCardBillDueDate(
                                tx = tx,
                                account = account,
                                accountBills = billsByAccount[tx.accountId].orEmpty(),
                                forecastToDueMonthOffset = forecastOffsetByAccount[tx.accountId] ?: 0,
                            )
                        val txStartMonth = FinancialCycle.cycleMonthForDate(txBillDue, cycleConfig).plusMonths(-(num - 1))
                        val txGroupKey =
                            OpenFinanceTransactionMapper.buildInstallmentGroupKey(
                                cardScope = account?.mappedCreditCardId ?: tx.accountId,
                                purchaseDate = tx.purchaseDate,
                                totalInstallments = total,
                                feeType = tx.feeType,
                                startYearMonth = txStartMonth,
                            )
                        val structuredMatch =
                            (!txGroupKey.isNullOrBlank() && txGroupKey == planMeta?.installmentGroupKey) ||
                                (
                                    tx.purchaseDate != null &&
                                        tx.purchaseDate == planMeta?.purchaseDate &&
                                        !tx.feeType.equals("ANNUAL_FEE", ignoreCase = true)
                                ) ||
                                (
                                    tx.feeType.equals("ANNUAL_FEE", ignoreCase = true) &&
                                        planMeta?.feeType.equals("ANNUAL_FEE", ignoreCase = true) &&
                                        abs(
                                            (plan.startYearMonth.year * 12 + plan.startYearMonth.month) -
                                                (txStartMonth.year * 12 + txStartMonth.month),
                                        ) <= 1
                                )
                        val cleanTxDesc =
                            OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(rawDesc, num, total)
                        if (!structuredMatch &&
                            !FinancialAnalytics.matchesCanonicalOrNormalized(cleanTxDesc, cleanPlanName, planCanonical)
                        ) {
                            return@mapNotNull null
                        }
                        Triple(tx, num, total)
                    }
                    .maxWithOrNull(compareBy<Triple<OpenFinanceTransaction, Int, Int>> { it.second }.thenBy { it.first.date })
                    ?: return@forEach

            val (tx, num, total) = matching
            val account = accountsById[tx.accountId]
            val billDueDate =
                OpenFinanceTransactionMapper.resolveCreditCardBillDueDate(
                    tx = tx,
                    account = account,
                    accountBills = billsByAccount[tx.accountId].orEmpty(),
                    forecastToDueMonthOffset = forecastOffsetByAccount[tx.accountId] ?: 0,
                )
            val txCycle = FinancialCycle.cycleMonthForDate(billDueDate, cycleConfig)
            val expectedStart = txCycle.plusMonths(-(num - 1))
            val expectedEnd = expectedStart.plusMonths(total - 1)
            val alreadyFinished = expectedEnd < currentCycleMonth
            runCatching {
                openFinanceRepository.upsertEntityMetadata(
                    tx.toEntityMetadata(
                        kind = OpenFinanceEntityKind.INSTALLMENT,
                        entityId = plan.id,
                        account = account,
                        syncedAtIso = syncedAtIso,
                        startYearMonth = expectedStart,
                    ),
                )
            }
            if (!alreadyFinished &&
                plan.startYearMonth == expectedStart &&
                plan.endYearMonth == expectedEnd &&
                plan.name == cleanPlanName
            ) {
                return@forEach
            }

            runCatching {
                val earliestYear = minOf(plan.startYearMonth.year, expectedStart.year)
                scheduleRepository?.deleteByRefAndKindFromDate(
                    refId = plan.id,
                    kind = ScheduleKind.INSTALLMENT,
                    fromDateInclusive = LocalDate(earliestYear, 1, 1),
                )
                val updatedPlan =
                    plan.copy(
                        name = cleanPlanName,
                        startYearMonth = expectedStart,
                        endYearMonth = expectedEnd,
                        active = !alreadyFinished,
                    )
                if (alreadyFinished) {
                    instRepo.upsert(updatedPlan)
                } else {
                    useCase(updatedPlan)
                    val (startD, _) = monthBounds(updatedPlan.startYearMonth)
                    val (_, endD) = monthBounds(updatedPlan.endYearMonth)
                    val schedRepo = scheduleRepository
                    if (schedRepo != null) {
                        schedRepo.byDateRange(startD, endD)
                            .filter { it.refId == updatedPlan.id && it.kind == ScheduleKind.INSTALLMENT && it.status == ScheduleStatus.DUE }
                            .forEach { sched ->
                                if (YearMonth.fromDate(sched.dueDate) < currentCycleMonth) {
                                    schedRepo.markStatus(sched.id, ScheduleStatus.PAID, syncedAtIso)
                                }
                            }
                    }
                }
                realigned++
            }
        }
        return realigned
    }

    private suspend fun backfillCleanAndReclassifyExisting(
        rawTransactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        creditBills: List<OpenFinanceCreditBill>,
        importedTargets: Map<String, Pair<String, String>>,
        alreadyImported: MutableSet<String>,
        categories: List<Category>,
        hasConnectedCreditCard: Boolean,
        today: LocalDate,
        cycleConfig: FinancialCycleConfig,
        syncedAtIso: String,
        existingInstallments: List<InstallmentPlan> = emptyList(),
        existingPlanMetadata: Map<String, OpenFinanceEntityMetadata> = emptyMap(),
    ): Int {
        if (importedTargets.isEmpty()) return 0
        val connectedAccounts = accountsById.values.toList()
        val billsByAccount = creditBills.groupBy { it.accountId }
        val forecastOffsetByAccount =
            OpenFinanceTransactionMapper.calibrateForecastOffsetsByAccount(rawTransactions, billsByAccount)
        val eligibleBatch =
            rawTransactions.filter { tx ->
                OpenFinanceTransactionMapper.isEligibleForLedger(
                    tx = tx,
                    account = accountsById[tx.accountId],
                    accountBills = billsByAccount[tx.accountId].orEmpty(),
                    today = today,
                    forecastToDueMonthOffset = forecastOffsetByAccount[tx.accountId] ?: 0,
                )
            }
        val pairedInternalIds = OpenFinanceTransactionMapper.detectInternalTransferExternalIds(eligibleBatch, connectedAccounts)
        val firstCatId = categories.firstOrNull()?.id
        val fallbackCatId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)
        val cleanupAlreadyApplied = settingsRepository.getString(KEY_CLEANUP_VERSION) == CURRENT_CLEANUP_VERSION
        val existingMetaByKey =
            openFinanceRepository.listAllEntityMetadata()
                .associateBy { "${it.entityKind.name}:${it.entityId}" }
        var changes = 0

        rawTransactions.forEach { tx ->
            val target = importedTargets[tx.externalId] ?: return@forEach
            val (targetKind, targetId) = target
            val account = accountsById[tx.accountId]
            val accountBills = billsByAccount[tx.accountId].orEmpty()
            val isCreditAccount = tx.accountType == OpenFinanceAccountType.CREDIT
            val forecastOffset = forecastOffsetByAccount[tx.accountId] ?: 0

            // Remove future-dated BANK scheduled debits or out-of-window future PENDING card installments.
            // Never delete eligible CREDIT expenses whose occurredAt is a future bill due date.
            val eligibleNow = OpenFinanceTransactionMapper.isEligibleForLedger(tx, account, accountBills, today, forecastOffset)
            if (!eligibleNow && targetKind == "EXPENSE") {
                runCatching { expenseRepository.delete(targetId) }
                runCatching { openFinanceRepository.deleteImportedTransaction(tx.externalId) }
                alreadyImported.remove(tx.externalId)
                changes++
                return@forEach
            }

            val displayTitle = OpenFinanceTransactionMapper.formatDisplayDescription(tx)
            val isNoise = OpenFinanceTransactionMapper.isInvoicePaymentNoise(tx, isCreditAccount, hasConnectedCreditCard)
            val isInternalTransfer =
                OpenFinanceTransactionMapper.isInternalBankTransfer(
                    tx = tx,
                    displayDescription = displayTitle,
                    pairedInternalIds = pairedInternalIds,
                    connectedAccounts = connectedAccounts,
                )
            if (isInternalTransfer || isNoise) {
                when (targetKind) {
                    "EXPENSE" -> runCatching { expenseRepository.delete(targetId) }
                    "INCOME" -> runCatching { incomeRepository.delete(targetId) }
                }
                runCatching { openFinanceRepository.deleteImportedTransaction(tx.externalId) }
                alreadyImported.remove(tx.externalId)
                changes++
                return@forEach
            }

            // Recover external-owner incomes (e.g. salary from an unconnected PJ/salary account) that were
            // mistakenly deleted by the v3.3.0 owner-name filter while keeping their imported marker row.
            if (targetKind == "INCOME" && incomeRepository.getById(targetId) == null) {
                val wasExternalOwnerCredit =
                    tx.accountType == OpenFinanceAccountType.BANK &&
                        tx.direction == OpenFinanceDirection.CREDIT &&
                        OpenFinanceTransactionMapper.isConnectedOwnerTransfer(
                            description = "${tx.descriptionRaw ?: tx.description} $displayTitle",
                            counterpartyName = tx.counterpartyName,
                            counterpartyDocument = tx.counterpartyDocument,
                            operationType = tx.operationType,
                            connectedAccounts = connectedAccounts,
                        )
                if (wasExternalOwnerCredit) {
                    runCatching { openFinanceRepository.deleteImportedTransaction(tx.externalId) }
                    alreadyImported.remove(tx.externalId)
                    changes++
                    return@forEach
                }
            }

            val effectiveDate =
                if (isCreditAccount) {
                    OpenFinanceTransactionMapper.resolveCreditCardBillDueDate(tx, account, accountBills, forecastOffset)
                } else {
                    tx.date
                }
            val originalPurchaseDate = if (isCreditAccount) tx.purchaseDate ?: tx.date else tx.purchaseDate
            val enrichedTx = tx.copy(date = effectiveDate, purchaseDate = originalPurchaseDate)
            val installmentStartMonth =
                if (enrichedTx.installmentNumber != null &&
                    enrichedTx.totalInstallments != null &&
                    enrichedTx.totalInstallments >= 2
                ) {
                    FinancialCycle.cycleMonthForDate(effectiveDate, cycleConfig).plusMonths(-(enrichedTx.installmentNumber - 1))
                } else {
                    null
                }

            val kind =
                when (targetKind) {
                    "INCOME" -> OpenFinanceEntityKind.INCOME
                    else -> OpenFinanceEntityKind.EXPENSE
                }
            runCatching {
                openFinanceRepository.upsertEntityMetadata(
                    enrichedTx.toEntityMetadata(
                        kind = kind,
                        entityId = targetId,
                        account = account,
                        syncedAtIso = syncedAtIso,
                        startYearMonth = installmentStartMonth,
                    ),
                )
            }

            if (targetKind == "INCOME" && isCreditAccount) {
                val existingIncome = incomeRepository.getById(targetId)
                if (existingIncome != null && existingIncome.receivedAt != effectiveDate) {
                    runCatching { incomeRepository.upsert(existingIncome.copy(receivedAt = effectiveDate)) }
                    changes++
                }
            }

            if (targetKind == "EXPENSE") {
                val existing = expenseRepository.getById(targetId) ?: return@forEach
                val matchedInstallmentPlan =
                    if (isCreditAccount && existingInstallments.isNotEmpty()) {
                        OpenFinanceTransactionMapper.matchExistingInstallmentPlan(
                            tx = enrichedTx,
                            account = account,
                            existingPlans = existingInstallments,
                            existingPlanMetadata = existingPlanMetadata,
                            cycleConfig = cycleConfig,
                        )
                    } else {
                        null
                    }
                val cleanTitle =
                    if (matchedInstallmentPlan != null) {
                        OpenFinanceTransactionMapper.formatInstallmentExpenseTitle(matchedInstallmentPlan.name, enrichedTx)
                    } else {
                        displayTitle
                    }
                val resolvedCat =
                    BrazilianMerchantBrain.resolveBestCategoryId(
                        description = "${tx.descriptionRaw ?: tx.description} $displayTitle",
                        merchantName = tx.merchantName,
                        businessName = tx.merchantBusinessName,
                        counterpartyName = tx.counterpartyName,
                        cnae = tx.merchantCnae,
                        providerCategory = tx.providerCategory,
                        categories = categories,
                        payeeMcc = tx.payeeMcc,
                    )
                val isFuelFix =
                    BrazilianMerchantBrain.isFuelMerchant(
                        description = "${tx.descriptionRaw ?: tx.description} $displayTitle",
                        businessName = tx.merchantBusinessName,
                        counterpartyName = tx.counterpartyName,
                        cnae = tx.merchantCnae,
                    )
                val mccResolvedCat = BrazilianMerchantBrain.suggestCategoryByMcc(tx.payeeMcc, categories)
                val providerResolvedCat = OpenFinanceTransactionMapper.matchProviderCategory(tx.providerCategory, categories)
                val isMccCorrectionOverProvider =
                    mccResolvedCat != null &&
                        providerResolvedCat != null &&
                        mccResolvedCat != providerResolvedCat &&
                        existing.categoryId == providerResolvedCat
                val targetCatId =
                    when {
                        matchedInstallmentPlan != null -> matchedInstallmentPlan.categoryId
                        !cleanupAlreadyApplied &&
                            resolvedCat != null &&
                            (
                                existing.categoryId == firstCatId ||
                                    existing.categoryId == fallbackCatId ||
                                    isFuelFix ||
                                    isMccCorrectionOverProvider
                            ) -> resolvedCat
                        !cleanupAlreadyApplied &&
                            firstCatId != null &&
                            fallbackCatId != null &&
                            firstCatId != fallbackCatId &&
                            existing.categoryId == firstCatId -> fallbackCatId
                        else -> existing.categoryId
                    }
                val mappedCardId =
                    if (existing.paymentMethod == PaymentMethod.CREDIT && (existing.creditCardId == null || !cleanupAlreadyApplied)) {
                        account?.mappedCreditCardId ?: existing.creditCardId
                    } else {
                        existing.creditCardId
                    }
                val prevMeta = existingMetaByKey["${OpenFinanceEntityKind.EXPENSE.name}:$targetId"]
                val existingNote = existing.note.orEmpty().trim()
                val existingNoteBase =
                    OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                        raw = existingNote,
                        installmentNumber = enrichedTx.installmentNumber,
                        totalInstallments = enrichedTx.totalInstallments,
                    ).trim()
                val knownAutoTitles =
                    buildSet {
                        add(tx.description.trim())
                        tx.descriptionRaw?.trim()?.let(::add)
                        prevMeta?.descriptionRaw?.trim()?.let(::add)
                        tx.merchantName?.trim()?.let(::add)
                        add(displayTitle.trim())
                        add(
                            OpenFinanceTransactionMapper.stripEmbeddedInstallmentSuffix(
                                raw = displayTitle,
                                installmentNumber = enrichedTx.installmentNumber,
                                totalInstallments = enrichedTx.totalInstallments,
                            ).trim(),
                        )
                    }.filter(String::isNotBlank).toSet()
                val noteLooksAutoGenerated =
                    existingNote.isBlank() ||
                        existingNote in knownAutoTitles ||
                        existingNoteBase in knownAutoTitles
                val targetDate = if (isCreditAccount) effectiveDate else existing.occurredAt
                val titleChanged =
                    noteLooksAutoGenerated && cleanTitle.isNotBlank() && cleanTitle != existing.note
                val catChanged = targetCatId != existing.categoryId
                val cardChanged = mappedCardId != existing.creditCardId
                val dateChanged = targetDate != existing.occurredAt
                if (titleChanged || catChanged || cardChanged || dateChanged) {
                    runCatching {
                        expenseRepository.upsert(
                            existing.copy(
                                occurredAt = targetDate,
                                categoryId = targetCatId,
                                note = if (titleChanged) cleanTitle else existing.note,
                                merchant = if (titleChanged) cleanTitle else existing.merchant,
                                creditCardId = mappedCardId,
                            ),
                        )
                    }
                    changes++
                }
            }
        }
        return changes
    }

    private suspend fun autoTrackEssentialNonCardBills(
        rawTransactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        existingSubscriptions: List<Subscription>,
        existingInstallments: List<InstallmentPlan>,
        categories: List<Category>,
        hasConnectedCreditCard: Boolean,
        today: LocalDate,
        cycleConfig: FinancialCycleConfig,
        syncedAt: Instant,
    ): Int {
        val useCase = upsertSubscriptionUseCase ?: return 0
        val fallbackCatId = BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories) ?: return 0
        val connectedAccounts = accountsById.values.toList()
        val activeExistingSubs = existingSubscriptions.filter { it.active }
        val subMetaById =
            openFinanceRepository
                .listAllEntityMetadata()
                .filter { it.entityKind == OpenFinanceEntityKind.SUBSCRIPTION }
                .associateBy { it.entityId }
        val trackedCanonicalKeys =
            buildSet {
                activeExistingSubs.forEach { sub ->
                    add(MerchantCleaner.canonicalMerchantKey(sub.name))
                    add(normalizeTransactionText(sub.name))
                    sub.matchKeyword?.takeIf(String::isNotBlank)?.let { kw ->
                        add(MerchantCleaner.canonicalMerchantKey(kw))
                        add(normalizeTransactionText(kw))
                    }
                    subMetaById[sub.id]?.let { meta ->
                        listOfNotNull(meta.descriptionRaw, meta.merchantName, meta.merchantBusinessName, meta.counterpartyName)
                            .forEach { raw ->
                                add(MerchantCleaner.canonicalMerchantKey(raw))
                                add(normalizeTransactionText(raw))
                            }
                    }
                }
                existingInstallments.filter { it.active }.forEach {
                    add(MerchantCleaner.canonicalMerchantKey(it.name))
                    add(normalizeTransactionText(it.name))
                }
            }.filter { it.length >= 3 }.toMutableSet()

        val currentCycle = FinancialCycle.cycleMonthForDate(today, cycleConfig)
        val minRecentCycle = currentCycle.plusMonths(-2)
        val persistedNonCardExpenses =
            expenseRepository
                .byDateRange(today.minus(DatePeriod(days = ESSENTIAL_BILL_LOOKBACK_DAYS)), today)
                .filter { it.paymentMethod != PaymentMethod.CREDIT }

        val candidatesByCanonical = linkedMapOf<String, MutableList<Pair<String, OpenFinanceTransaction>>>()
        rawTransactions
            .filter { tx ->
                tx.accountType == OpenFinanceAccountType.BANK &&
                    tx.direction == OpenFinanceDirection.DEBIT &&
                    tx.amountCents >= MIN_ESSENTIAL_BILL_CENTS &&
                    tx.date <= today &&
                    !tx.status.equals("PENDING", ignoreCase = true) &&
                    !OpenFinanceTransactionMapper.isInvoicePaymentNoise(
                        tx = tx,
                        isCreditAccount = false,
                        hasConnectedCreditCard = hasConnectedCreditCard,
                    ) &&
                    !OpenFinanceTransactionMapper.isInternalBankTransfer(tx, connectedAccounts = connectedAccounts)
            }
            .sortedByDescending { it.date }
            .forEach { tx ->
                val isEssential =
                    BrazilianMerchantBrain.isEssentialRecurringBill(
                        description = "${tx.descriptionRaw ?: tx.description}",
                        businessName = tx.merchantBusinessName,
                        counterpartyName = tx.counterpartyName,
                        cnae = tx.merchantCnae,
                        providerCategory = tx.providerCategory,
                    )
                if (!isEssential) return@forEach
                val cleanName = OpenFinanceTransactionMapper.formatDisplayDescription(tx).take(80)
                val canonicalKey = MerchantCleaner.canonicalMerchantKey(cleanName)
                if (canonicalKey.length < 3) return@forEach
                candidatesByCanonical.getOrPut(canonicalKey) { mutableListOf() }.add(cleanName to tx)
            }

        var added = 0
        candidatesByCanonical.forEach { (canonicalKey, entries) ->
            if (trackedCanonicalKeys.any { it == canonicalKey || it.contains(canonicalKey) || canonicalKey.contains(it) }) {
                return@forEach
            }
            val persistedMatchingCycles =
                persistedNonCardExpenses
                    .filter { exp ->
                        val expKey = MerchantCleaner.canonicalMerchantKey(exp.displayDescription().orEmpty())
                        expKey.length >= 3 &&
                            (expKey == canonicalKey || expKey.contains(canonicalKey) || canonicalKey.contains(expKey))
                    }
                    .map { FinancialCycle.cycleMonthForDate(it.occurredAt, cycleConfig) }
            val distinctCycles =
                (
                    entries.map { FinancialCycle.cycleMonthForDate(it.second.date, cycleConfig) } +
                        persistedMatchingCycles
                )
                    .distinct()
                    .sortedByDescending { it.year * 100 + it.month }
            // Rule #3: never auto-create a recurring subscription from a single occurrence; require >= 2
            // distinct financial cycles and recent activity (within the last 2 cycles).
            if (distinctCycles.size < 2 || distinctCycles.first() < minRecentCycle) return@forEach

            val (latestCleanName, latestTx) = entries.first()
            val catId =
                BrazilianMerchantBrain.resolveBestCategoryId(
                    description = "${latestTx.descriptionRaw ?: latestTx.description} $latestCleanName",
                    merchantName = latestTx.merchantName,
                    businessName = latestTx.merchantBusinessName,
                    counterpartyName = latestTx.counterpartyName,
                    cnae = latestTx.merchantCnae,
                    providerCategory = latestTx.providerCategory,
                    categories = categories,
                    payeeMcc = latestTx.payeeMcc,
                ) ?: fallbackCatId
            val subId = idFactory("sub")
            val typicalDay =
                (entries.map { it.second.date.day }.sorted()[entries.size / 2]).coerceIn(1, 28)
            val amountTol = maxOf(100L, latestTx.amountCents / 100L)
            val alreadyTrackedByAmountAndDay =
                activeExistingSubs.any { existing ->
                    existing.categoryId == catId &&
                        abs(existing.amountCents - latestTx.amountCents) <= amountTol &&
                        abs(existing.billingDay - typicalDay) <= 3
                }
            if (alreadyTrackedByAmountAndDay) return@forEach
            runCatching {
                useCase(
                    subscription =
                        Subscription(
                            id = subId,
                            name = latestCleanName,
                            amountCents = latestTx.amountCents,
                            billingDay = typicalDay,
                            categoryId = catId,
                            startYearMonth = currentCycle,
                            active = true,
                            matchKeyword = latestCleanName,
                        ),
                    monthsAhead = 12,
                    scheduleStartYearMonth = currentCycle,
                    persistSubscription = true,
                )
                openFinanceRepository.upsertEntityMetadata(
                    latestTx.toEntityMetadata(
                        kind = OpenFinanceEntityKind.SUBSCRIPTION,
                        entityId = subId,
                        account = accountsById[latestTx.accountId],
                        syncedAtIso = syncedAt.toString(),
                    ),
                )
                if (currentCycle in distinctCycles) {
                    val (mStart, mEnd) = monthBounds(currentCycle)
                    scheduleRepository
                        ?.byDateRange(mStart, mEnd)
                        ?.firstOrNull { it.refId == subId }
                        ?.let { sched ->
                            scheduleRepository.markStatus(sched.id, ScheduleStatus.PAID, syncedAt.toString())
                        }
                }
                trackedCanonicalKeys += canonicalKey
                added++
            }
        }
        return added
    }

    private suspend fun autoTrackDetectedInstallments(
        candidates: List<DetectedOpenFinanceInstallment>,
        rawTransactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        currentCycleMonth: YearMonth,
        cycleConfig: FinancialCycleConfig,
        syncedAtIso: String,
    ): Int {
        val useCase = createInstallmentPlanUseCase ?: return 0
        if (candidates.isEmpty()) return 0
        var added = 0
        candidates.forEach { candidate ->
            runCatching {
                val planId = idFactory("inst")
                val totalCents = candidate.monthlyAmountCents * candidate.totalInstallments.toLong()
                val plan =
                    InstallmentPlan(
                        id = planId,
                        name = candidate.name.take(80),
                        totalInstallments = candidate.totalInstallments,
                        totalAmountCents = totalCents,
                        monthlyAmountCents = candidate.monthlyAmountCents,
                        startYearMonth = candidate.startYearMonth,
                        endYearMonth = candidate.endYearMonth,
                        categoryId = candidate.categoryId,
                        active = true,
                        creditCardId = candidate.creditCardId,
                    )
                useCase(plan)
                // Immediately mark past-cycle installment items PAID so historical months never accrue fake dues.
                val (startD, _) = monthBounds(plan.startYearMonth)
                val (_, endD) = monthBounds(plan.endYearMonth)
                val schedRepo = scheduleRepository
                if (schedRepo != null) {
                    schedRepo.byDateRange(startD, endD)
                        .filter { it.refId == planId && it.kind == ScheduleKind.INSTALLMENT && it.status == ScheduleStatus.DUE }
                        .forEach { sched ->
                            if (YearMonth.fromDate(sched.dueDate) < currentCycleMonth) {
                                schedRepo.markStatus(sched.id, ScheduleStatus.PAID, syncedAtIso)
                            }
                        }
                }
                val matchingTx =
                    candidate.sourceExternalId?.let { extId ->
                        rawTransactions.firstOrNull { it.externalId == extId }
                    } ?: rawTransactions.firstOrNull { tx ->
                        tx.accountType == OpenFinanceAccountType.CREDIT &&
                            abs(tx.amountCents - candidate.monthlyAmountCents) <= maxOf(200L, (candidate.monthlyAmountCents * 2L) / 100L) &&
                            (
                                tx.totalInstallments == candidate.totalInstallments ||
                                    normalizeTransactionText(tx.description).contains(normalizeTransactionText(candidate.name))
                            )
                    }
                if (matchingTx != null) {
                    openFinanceRepository.upsertEntityMetadata(
                        matchingTx.toEntityMetadata(
                            kind = OpenFinanceEntityKind.INSTALLMENT,
                            entityId = planId,
                            account = accountsById[matchingTx.accountId],
                            syncedAtIso = syncedAtIso,
                            startYearMonth = candidate.startYearMonth,
                            installmentGroupKeyOverride = candidate.installmentGroupKey,
                        ),
                    )
                }
                added++
            }
        }
        if (added > 0) {
            reconcileActiveCommitmentsAgainstLedger(currentCycleMonth, cycleConfig, syncedAtIso)
        }
        return added
    }

    /**
     * Marks active [Subscription] and [InstallmentPlan] `DUE` schedule items in [currentCycleMonth]
     * and `[currentCycleMonth + 1]` (already-billed open card cycles) as `PAID` whenever a matching
     * expense already exists in that financial cycle, preventing any double-counting between `Despesas`
     * and `Cobranças`.
     */
    private suspend fun reconcileActiveCommitmentsAgainstLedger(
        currentCycleMonth: YearMonth,
        cycleConfig: FinancialCycleConfig,
        syncedAtIso: String,
        accounts: List<OpenFinanceAccount> = emptyList(),
        creditBills: List<OpenFinanceCreditBill> = emptyList(),
        today: LocalDate = now().toLocalDateTime(TimeZone.currentSystemDefault()).date,
    ): Int {
        val schedRepo = scheduleRepository ?: return 0
        val activeSubsById = subscriptionRepository?.listActive().orEmpty().associateBy { it.id }
        val activeInstById = installmentRepository?.listActive().orEmpty().associateBy { it.id }
        val activePlannedById = plannedExpenseRepository?.listActive().orEmpty().associateBy { it.id }
        if (activeSubsById.isEmpty() && activeInstById.isEmpty() && activePlannedById.isEmpty()) return 0
        val allMetaByKey =
            openFinanceRepository
                .listAllEntityMetadata()
                .associateBy { "${it.entityKind.name}:${it.entityId}" }
        val activeCards = creditCardRepository.listActive()
        val creditAccountByCardId =
            accounts
                .filter { it.enabled && it.type == OpenFinanceAccountType.CREDIT && it.mappedCreditCardId != null }
                .associateBy { it.mappedCreditCardId!! }
        val billsByAccountId = creditBills.groupBy { it.accountId }

        val targetCycles =
            buildSet {
                add(currentCycleMonth)
                add(currentCycleMonth.plusMonths(1))
                activePlannedById.values
                    .filter { it.isCardBillPartial }
                    .forEach { add(FinancialCycle.cycleMonthForDate(it.dueDate, cycleConfig)) }
            }

        var reconciled = 0
        targetCycles.forEach { targetCycle ->
            val (cycleStart, cycleEnd) = FinancialCycle.bounds(targetCycle, cycleConfig)
            val cycleExpenses = expenseRepository.byDateRange(cycleStart, cycleEnd)
            val dueInCycle = schedRepo.dueItemsForCycle(targetCycle, cycleConfig)
            if (dueInCycle.isEmpty()) return@forEach

            val partialSchedules =
                mutableListOf<Pair<com.samluiz.gyst.domain.model.PaymentScheduleItem, com.samluiz.gyst.domain.model.PlannedExpense>>()

            // Pass 1: reconcile subscriptions, installments, and regular planned expenses against posted expenses
            if (cycleExpenses.isNotEmpty()) {
                dueInCycle.forEach { sched ->
                    when (sched.kind) {
                        ScheduleKind.SUBSCRIPTION -> {
                            val sub = activeSubsById[sched.refId] ?: return@forEach
                            val endYm = sub.endYearMonth
                            if (endYm != null && targetCycle > endYm) {
                                runCatching {
                                    schedRepo.deleteByRefAndKindFromDate(
                                        refId = sub.id,
                                        kind = ScheduleKind.SUBSCRIPTION,
                                        fromDateInclusive = LocalDate(endYm.plusMonths(1).year, endYm.plusMonths(1).month, 1),
                                    )
                                }
                                reconciled++
                                return@forEach
                            }
                            val paid =
                                cycleExpenses.any { exp ->
                                    FinancialAnalytics.expenseMatchesSubscription(
                                        expense = exp,
                                        subscription = sub,
                                        scheduledAmountCents = sched.amountCents,
                                    )
                                }
                            if (paid) {
                                runCatching { schedRepo.markStatus(sched.id, ScheduleStatus.PAID, syncedAtIso) }
                                reconciled++
                            }
                        }
                        ScheduleKind.INSTALLMENT -> {
                            val plan = activeInstById[sched.refId] ?: return@forEach
                            val planMeta = allMetaByKey["${OpenFinanceEntityKind.INSTALLMENT.name}:${plan.id}"]
                            val matchedByExpense =
                                cycleExpenses.any { exp ->
                                    FinancialAnalytics.expenseMatchesInstallment(
                                        expense = exp,
                                        plan = plan,
                                        scheduledAmountCents = sched.amountCents,
                                        expenseMeta = allMetaByKey["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"],
                                        planMeta = planMeta,
                                    )
                                }
                            val closedBillArrivedForCard =
                                plan.creditCardId?.let { cardId ->
                                    val linkedAccount = creditAccountByCardId[cardId]
                                    val matchedBill =
                                        linkedAccount?.let { acc ->
                                            billsByAccountId[acc.id].orEmpty()
                                                .filter { FinancialCycle.cycleMonthForDate(it.dueDate, cycleConfig) == targetCycle }
                                                .maxByOrNull { it.dueDate }
                                        }
                                    matchedBill != null && (matchedBill.totalAmountCents > 0L || matchedBill.isPaid)
                                } ?: false
                            if (matchedByExpense || closedBillArrivedForCard) {
                                runCatching { schedRepo.markStatus(sched.id, ScheduleStatus.PAID, syncedAtIso) }
                                reconciled++
                            }
                        }
                        ScheduleKind.PLANNED -> {
                            val planned = activePlannedById[sched.refId] ?: return@forEach
                            if (planned.isCardBillPartial) {
                                partialSchedules += sched to planned
                                return@forEach
                            }
                            val plannedTokens =
                                MerchantCleaner.cleanDisplayTitle(planned.name)
                                    .lowercase()
                                    .split(Regex("[^a-z0-9]+"))
                                    .filter { it.length >= 3 }
                            val candidateExpenses =
                                if (!planned.creditCardId.isNullOrBlank()) {
                                    cycleExpenses.filter { it.creditCardId == planned.creditCardId }
                                } else {
                                    cycleExpenses
                                }
                            val paid =
                                candidateExpenses.any { exp ->
                                    val expNorm = MerchantCleaner.cleanDisplayTitle(exp.displayDescription().orEmpty()).lowercase()
                                    val amountDiff = abs(exp.amountCents - sched.amountCents)
                                    val amountTolerance = maxOf(200L, (sched.amountCents * 15L) / 100L)
                                    val nameMatch =
                                        plannedTokens.isNotEmpty() &&
                                            plannedTokens.all { tok -> expNorm.contains(tok) }
                                    val exactAmountMatch =
                                        amountDiff == 0L &&
                                            (
                                                !planned.creditCardId.isNullOrBlank() ||
                                                    abs(exp.occurredAt.toEpochDays() - planned.dueDate.toEpochDays()) <= 5
                                            )
                                    (nameMatch && amountDiff <= amountTolerance) || exactAmountMatch
                                }
                            if (paid) {
                                runCatching { schedRepo.markStatus(sched.id, ScheduleStatus.PAID, syncedAtIso) }
                                reconciled++
                            }
                        }
                    }
                }
            } else {
                dueInCycle.forEach { sched ->
                    when (sched.kind) {
                        ScheduleKind.PLANNED -> {
                            val planned = activePlannedById[sched.refId] ?: return@forEach
                            if (planned.isCardBillPartial) {
                                partialSchedules += sched to planned
                            }
                        }
                        ScheduleKind.INSTALLMENT -> {
                            val plan = activeInstById[sched.refId] ?: return@forEach
                            val cardId = plan.creditCardId ?: return@forEach
                            val linkedAccount = creditAccountByCardId[cardId]
                            val matchedBill =
                                linkedAccount?.let { acc ->
                                    billsByAccountId[acc.id].orEmpty()
                                        .filter { FinancialCycle.cycleMonthForDate(it.dueDate, cycleConfig) == targetCycle }
                                        .maxByOrNull { it.dueDate }
                                }
                            if (matchedBill != null && (matchedBill.totalAmountCents > 0L || matchedBill.isPaid)) {
                                runCatching { schedRepo.markStatus(sched.id, ScheduleStatus.PAID, syncedAtIso) }
                                reconciled++
                            }
                        }
                        else -> Unit
                    }
                }
            }

            // Self-heal future-cycle installment schedules prematurely marked PAID without any
            // matching expense or closed card statement in `targetCycle` (e.g. Mercado Pago 2/2
            // installments not yet posted to `/transactions` before statement closing).
            if (targetCycle > currentCycleMonth) {
                val (monthStart, monthEnd) = monthBounds(targetCycle)
                val paidFutureInstallments =
                    schedRepo
                        .byDateRange(monthStart, monthEnd)
                        .filter { it.kind == ScheduleKind.INSTALLMENT && it.status == ScheduleStatus.PAID }
                paidFutureInstallments.forEach { sched ->
                    val plan = activeInstById[sched.refId] ?: return@forEach
                    if (targetCycle < plan.startYearMonth || targetCycle > plan.endYearMonth) return@forEach
                    val planMeta = allMetaByKey["${OpenFinanceEntityKind.INSTALLMENT.name}:${plan.id}"]
                    val matchedByExpense =
                        cycleExpenses.any { exp ->
                            FinancialAnalytics.expenseMatchesInstallment(
                                expense = exp,
                                plan = plan,
                                scheduledAmountCents = sched.amountCents,
                                expenseMeta = allMetaByKey["${OpenFinanceEntityKind.EXPENSE.name}:${exp.id}"],
                                planMeta = planMeta,
                            )
                        }
                    val closedBillArrivedForCard =
                        plan.creditCardId?.let { cardId ->
                            val linkedAccount = creditAccountByCardId[cardId]
                            val matchedBill =
                                linkedAccount?.let { acc ->
                                    billsByAccountId[acc.id].orEmpty()
                                        .filter { FinancialCycle.cycleMonthForDate(it.dueDate, cycleConfig) == targetCycle }
                                        .maxByOrNull { it.dueDate }
                                }
                            matchedBill != null && (matchedBill.totalAmountCents > 0L || matchedBill.isPaid)
                        } ?: false
                    if (!matchedByExpense && !closedBillArrivedForCard) {
                        runCatching { schedRepo.markStatus(sched.id, ScheduleStatus.DUE, null) }
                        reconciled++
                    }
                }
            }

            // Pass 2: auto-reconcile or shrink provisional open-bill partials once Pluggy closes `/bills`
            // or open-bill card transactions arrive for that card & cycle.
            if (partialSchedules.isNotEmpty()) {
                val remainingDueInCycle = schedRepo.dueItemsForCycle(targetCycle, cycleConfig)
                val cardSummariesById =
                    FinancialAnalytics.computeOpenCardBills(
                        cards = activeCards,
                        expenses = cycleExpenses,
                        openFinanceAccounts = accounts,
                        today = today,
                        creditBills = creditBills,
                        selectedMonth = targetCycle,
                        cycleConfig = cycleConfig,
                        selectedMonthSchedules = remainingDueInCycle,
                        installments = activeInstById.values.toList(),
                        subscriptions = activeSubsById.values.toList(),
                        entityMetadata = allMetaByKey,
                        plannedExpenses = activePlannedById.values.toList(),
                    ).associateBy { it.cardId }

                partialSchedules.forEach { (sched, planned) ->
                    val cardId = planned.creditCardId ?: return@forEach
                    val linkedAccount = creditAccountByCardId[cardId]
                    val matchedBill =
                        linkedAccount?.let { acc ->
                            billsByAccountId[acc.id].orEmpty()
                                .filter { FinancialCycle.cycleMonthForDate(it.dueDate, cycleConfig) == targetCycle }
                                .maxByOrNull { it.dueDate }
                        }
                    val closedBillArrived =
                        matchedBill != null && (matchedBill.totalAmountCents > 0L || matchedBill.isPaid)
                    val summary = cardSummariesById[cardId]
                    val accountedBeforePartial = summary?.accountedBeforePartialCents ?: 0L
                    val newResidual = (planned.amountCents - accountedBeforePartial).coerceAtLeast(0L)

                    when {
                        closedBillArrived || newResidual <= 0L -> {
                            runCatching { schedRepo.markStatus(sched.id, ScheduleStatus.PAID, syncedAtIso) }
                            runCatching { plannedExpenseRepository?.upsert(planned.copy(active = false)) }
                            reconciled++
                        }
                        newResidual != sched.amountCents -> {
                            runCatching { schedRepo.upsert(sched.copy(amountCents = newResidual)) }
                            reconciled++
                        }
                    }
                }
            }
        }
        return reconciled
    }

    private fun OpenFinanceTransaction.toEntityMetadata(
        kind: OpenFinanceEntityKind,
        entityId: String,
        account: OpenFinanceAccount?,
        syncedAtIso: String,
        startYearMonth: YearMonth? = null,
        installmentGroupKeyOverride: String? = null,
    ): OpenFinanceEntityMetadata {
        val groupKey =
            installmentGroupKeyOverride
                ?: OpenFinanceTransactionMapper.buildInstallmentGroupKey(
                    cardScope = account?.mappedCreditCardId ?: accountId,
                    purchaseDate = purchaseDate,
                    totalInstallments = totalInstallments,
                    feeType = feeType,
                    startYearMonth = startYearMonth,
                )
        return OpenFinanceEntityMetadata(
            entityKind = kind,
            entityId = entityId,
            externalId = externalId,
            institutionName = institutionName,
            accountName = account?.name,
            accountNumber = account?.number,
            operationType = operationType,
            descriptionRaw = descriptionRaw ?: description,
            providerCategory = providerCategory,
            merchantName = merchantName,
            merchantBusinessName = merchantBusinessName,
            merchantCnpj = merchantCnpj,
            merchantCnae = merchantCnae,
            counterpartyName = counterpartyName,
            counterpartyDocument = counterpartyDocument,
            counterpartyBank = counterpartyBank,
            cardLastDigits = cardLastDigits,
            installmentNumber = installmentNumber,
            totalInstallments = totalInstallments,
            totalPurchaseCents = totalPurchaseCents,
            purchaseDate = purchaseDate,
            billId = billId,
            payeeMcc = payeeMcc,
            billForecastMonth = billForecastMonth,
            transactionDateTime = transactionDateTime,
            paymentType = paymentType,
            feeType = feeType,
            installmentGroupKey = groupKey,
            syncedAtIso = syncedAtIso,
        )
    }

    private suspend fun obtainApiKey(
        clientId: String,
        clientSecret: String,
    ): String {
        val currentNow = now().epochSeconds
        val existing = cachedApiKey
        if (!existing.isNullOrBlank() && currentNow < cachedApiKeyExpiresAtEpochSeconds) {
            return existing
        }
        val fresh = provider.authenticate(clientId, clientSecret)
        cachedApiKey = fresh
        cachedApiKeyExpiresAtEpochSeconds = currentNow + API_KEY_TTL_SECONDS
        return fresh
    }

    private suspend fun buildReviewItemsWithRules(
        transactions: List<OpenFinanceTransaction>,
        accountsById: Map<String, OpenFinanceAccount>,
        alreadyImportedExternalIds: Set<String>,
        existingExpenses: List<Expense>,
        existingIncomes: List<IncomeEntry>,
        categories: List<Category>,
        hasConnectedCreditCard: Boolean,
        dueScheduleItems: List<com.samluiz.gyst.domain.model.PaymentScheduleItem>,
        commitmentNamesByRefId: Map<String, String>,
        today: LocalDate,
        cycleConfig: FinancialCycleConfig,
        creditBills: List<OpenFinanceCreditBill>,
        alreadyImportedTargetIds: Set<String>,
        existingInstallments: List<InstallmentPlan>,
        existingPlanMetadata: Map<String, OpenFinanceEntityMetadata>,
    ): List<OpenFinanceReviewItem> =
        OpenFinanceTransactionMapper.buildReviewItems(
            transactions = transactions,
            accountsById = accountsById,
            alreadyImportedExternalIds = alreadyImportedExternalIds,
            existingExpenses = existingExpenses,
            existingIncomes = existingIncomes,
            categories = categories,
            hasConnectedCreditCard = hasConnectedCreditCard,
            dueScheduleItems = dueScheduleItems,
            commitmentNamesByRefId = commitmentNamesByRefId,
            today = today,
            cycleConfig = cycleConfig,
            creditBills = creditBills,
            alreadyImportedTargetIds = alreadyImportedTargetIds,
            existingInstallments = existingInstallments,
            existingPlanMetadata = existingPlanMetadata,
            merchantRules = merchantRuleRepository?.listActive().orEmpty(),
        )

    private fun computeLookbackStartDate(
        today: LocalDate,
        lastSyncedAtIso: String?,
        defaultLookbackDays: Int,
    ): LocalDate {
        val fallback = today.minus(DatePeriod(days = defaultLookbackDays.coerceIn(7, 90)))
        val lastDate =
            lastSyncedAtIso
                ?.let { runCatching { Instant.parse(it).toLocalDateTime(TimeZone.currentSystemDefault()).date }.getOrNull() }
                ?: return fallback
        // Overlap 10 days to catch delayed settlements and recover recent updates safely; externalId guarantees idempotency.
        val overlapped = lastDate.minus(DatePeriod(days = LOOKBACK_OVERLAP_DAYS))
        return if (overlapped > fallback) overlapped else fallback
    }

    private fun resolveItemIdentity(
        rawItem: OpenFinanceItemInfo,
        rawAccounts: List<OpenFinanceAccount>,
        override: StoredItemBrandOverride?,
    ): OpenFinanceItemInfo {
        val overrideBrand = BrazilianBankBrand.fromId(override?.brandId)
        val overrideLabel = override?.label?.takeIf(String::isNotBlank)
        if (overrideBrand != null || overrideLabel != null) {
            return rawItem.copy(
                institutionName = overrideLabel ?: overrideBrand?.displayName ?: rawItem.institutionName,
                brandId = overrideBrand?.id ?: rawItem.brandId,
                customLabel = overrideLabel ?: overrideBrand?.displayName,
            )
        }
        val detectedBrand =
            BrazilianBankBrand.resolveFromHints(
                buildList {
                    add(rawItem.institutionName)
                    rawAccounts.forEach { acc ->
                        add(acc.name)
                        add(acc.institutionName)
                        add(acc.number)
                    }
                },
            )
        if (detectedBrand != null) {
            return rawItem.copy(
                institutionName = detectedBrand.displayName,
                brandId = detectedBrand.id,
            )
        }
        if (BrazilianBankBrand.isGenericProxyName(rawItem.institutionName)) {
            val distinctiveAccountName =
                rawAccounts
                    .map { it.name.trim() }
                    .firstOrNull { name ->
                        val norm = normalizeTransactionText(name)
                        norm.isNotBlank() &&
                            norm != "conta corrente" &&
                            norm != "conta poupanca" &&
                            norm != "cartao de credito" &&
                            !BrazilianBankBrand.isGenericProxyName(name)
                    }
            if (distinctiveAccountName != null) {
                return rawItem.copy(institutionName = distinctiveAccountName.take(24))
            }
        }
        return rawItem
    }

    private suspend fun ensureCreditCardForAccount(
        account: OpenFinanceAccount,
        activeCards: MutableList<CreditCard>,
        claimedCardIds: Set<String>,
    ): String? {
        guessCreditCardId(account, activeCards, claimedCardIds)?.let { return it }
        val baseName =
            if (normalizeTransactionText(account.name).contains(normalizeTransactionText(account.institutionName))) {
                account.name
            } else if (BrazilianBankBrand.isGenericProxyName(account.institutionName)) {
                account.name
            } else {
                "${account.institutionName} ${account.name}".trim()
            }
        val ownerFirst =
            account.ownerName
                ?.trim()
                ?.split(' ')
                ?.firstOrNull { it.length >= 2 }
                ?.lowercase()
                ?.replaceFirstChar { it.titlecase() }
        val numberLast4 = account.number?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.length == 4 }
        val duplicateBase =
            activeCards.any { normalizeTransactionText(it.name) == normalizeTransactionText(baseName) }
        val differentiatedName =
            when {
                duplicateBase && ownerFirst != null -> "$baseName • $ownerFirst"
                duplicateBase && numberLast4 != null -> "$baseName •••• $numberLast4"
                else -> baseName
            }.take(36)
        val newCard =
            CreditCard(
                id = idFactory("card"),
                name = differentiatedName.ifBlank { "Cartão" },
                closingDay = (account.creditClosingDay ?: 25).coerceIn(1, 31),
                dueDay = (account.creditDueDay ?: 5).coerceIn(1, 31),
                active = true,
            )
        runCatching { creditCardRepository.upsert(newCard) }
        activeCards += newCard
        return newCard.id
    }

    private suspend fun syncCreditCardDaysFromBills(
        cardId: String?,
        bills: List<OpenFinanceCreditBill>,
        activeCards: MutableList<CreditCard>,
    ) {
        if (cardId == null || bills.isEmpty()) return
        val latest = bills.maxByOrNull { it.dueDate } ?: return
        val idx = activeCards.indexOfFirst { it.id == cardId }
        if (idx < 0) return
        val existing = activeCards[idx]
        val newClosing = latest.closingDate?.day?.coerceIn(1, 31) ?: existing.closingDay
        val newDue = latest.dueDate.day.coerceIn(1, 31)
        if (newClosing != existing.closingDay || newDue != existing.dueDay) {
            val updated = existing.copy(closingDay = newClosing, dueDay = newDue)
            runCatching { creditCardRepository.upsert(updated) }
            activeCards[idx] = updated
        }
    }

    private suspend fun syncSavingsReservesFromOpenFinance(
        accounts: List<OpenFinanceAccount>,
        investments: List<OpenFinanceInvestment>,
        syncedAt: Instant,
        successfulInvestmentItemIds: Set<String> = emptySet(),
        configuredItemIds: Set<String> = accounts.mapTo(mutableSetOf()) { it.itemId },
    ) {
        val repo = savingsRepository ?: return
        val ignoredExternalIds = loadIgnoredReserveExternalIds()
        val reserveItemIdsByExtId = loadReserveItemIds().toMutableMap()
        val activePositiveInvExtIds =
            investments
                .filter { it.balanceCents > 0L }
                .mapTo(mutableSetOf()) { "pluggy:inv:${it.id}" }
        val activePositiveSavingsExtIds =
            accounts
                .filter {
                    it.enabled &&
                        it.type == OpenFinanceAccountType.BANK &&
                        it.subtype.equals("SAVINGS_ACCOUNT", ignoreCase = true) &&
                        (it.balanceCents ?: 0L) > 0L
                }
                .mapTo(mutableSetOf()) { "pluggy:sav:${it.id}" }
        val accountsById = accounts.associateBy { it.id }
        val allConfiguredInvestmentsSucceeded =
            configuredItemIds.isNotEmpty() && successfulInvestmentItemIds.containsAll(configuredItemIds)

        // Remove legacy checking-balance `Reserva automática` entries, ignored reserves, and stale
        // Open Finance reserves whose item succeeded (or was removed from config) or whose savings
        // account is disabled / zero-balance. Never wipe reserves when an item's fetch failed.
        repo.listReserves()
            .filter { reserve ->
                val ext = reserve.externalId.orEmpty()
                when {
                    ext.startsWith("pluggy:autoinv:") || ext in ignoredExternalIds -> true
                    ext.startsWith("pluggy:inv:") -> {
                        val mappedItemId = reserveItemIdsByExtId[ext]
                        val itemRemoved = mappedItemId != null && mappedItemId !in configuredItemIds
                        val itemSucceededAndMissing =
                            mappedItemId != null &&
                                mappedItemId in successfulInvestmentItemIds &&
                                ext !in activePositiveInvExtIds
                        val legacyAllSucceededAndMissing =
                            mappedItemId == null &&
                                allConfiguredInvestmentsSucceeded &&
                                ext !in activePositiveInvExtIds
                        itemRemoved || itemSucceededAndMissing || legacyAllSucceededAndMissing
                    }
                    ext.startsWith("pluggy:sav:") -> {
                        val accId = ext.removePrefix("pluggy:sav:")
                        val acc = accountsById[accId]
                        if (acc != null) {
                            ext !in activePositiveSavingsExtIds
                        } else {
                            // Account no longer exists in any configured/cached item
                            ext !in activePositiveSavingsExtIds
                        }
                    }
                    else -> false
                }
            }
            .forEach { stale ->
                stale.externalId?.let(reserveItemIdsByExtId::remove)
                runCatching { repo.deleteReserve(stale.id) }
            }

        investments.forEach { inv ->
            if (inv.balanceCents <= 0L) return@forEach
            val extId = "pluggy:inv:${inv.id}"
            if (extId in ignoredExternalIds) return@forEach
            val existing = repo.findReserveByExternalId(extId)
            val kind =
                when (inv.type.uppercase()) {
                    "FIXED_INCOME", "MUTUAL_FUND", "EQUITY", "ETF", "COE", "SECURITY" -> ReserveKind.INVESTMENT
                    else -> ReserveKind.PIGGY_BANK
                }
            val reserveId = existing?.id ?: idFactory("res")
            reserveItemIdsByExtId[extId] = inv.itemId
            repo.upsertReserve(
                SavingsReserve(
                    id = reserveId,
                    name = inv.name,
                    kind = existing?.kind ?: kind,
                    source = ReserveSource.OPEN_FINANCE_INVESTMENT,
                    balanceCents = inv.balanceCents,
                    institutionName = inv.institutionName,
                    externalId = extId,
                    linkedGoalId = existing?.linkedGoalId,
                    note = inv.rateDisplay ?: inv.subtype ?: inv.type,
                    updatedAt = syncedAt,
                    active = true,
                ),
            )
            runCatching {
                openFinanceRepository.upsertEntityMetadata(
                    OpenFinanceEntityMetadata(
                        entityKind = OpenFinanceEntityKind.RESERVE,
                        entityId = reserveId,
                        externalId = inv.id,
                        institutionName = inv.institutionName,
                        operationType = inv.subtype ?: inv.type,
                        providerCategory = inv.type,
                        investmentCode = inv.code,
                        investmentIsin = inv.isin,
                        investmentIssuer = inv.issuer,
                        investmentRate = inv.rateDisplay,
                        investmentGrossCents = inv.grossAmountCents,
                        investmentProfitCents = inv.profitCents,
                        investmentTaxesCents = inv.taxesCents,
                        investmentDueDate = inv.dueDate,
                        syncedAtIso = syncedAt.toString(),
                    ),
                )
            }
        }
        accounts.filter { it.enabled && it.type == OpenFinanceAccountType.BANK }.forEach { acc ->
            val isSavingsSubtype = acc.subtype.equals("SAVINGS_ACCOUNT", ignoreCase = true)
            if (isSavingsSubtype && (acc.balanceCents ?: 0L) > 0L) {
                val extId = "pluggy:sav:${acc.id}"
                if (extId in ignoredExternalIds) return@forEach
                val existing = repo.findReserveByExternalId(extId)
                val reserveId = existing?.id ?: idFactory("res")
                reserveItemIdsByExtId[extId] = acc.itemId
                repo.upsertReserve(
                    SavingsReserve(
                        id = reserveId,
                        name = "${acc.institutionName} • ${acc.name}",
                        kind = existing?.kind ?: ReserveKind.PIGGY_BANK,
                        source = ReserveSource.OPEN_FINANCE_ACCOUNT,
                        balanceCents = acc.balanceCents ?: 0L,
                        institutionName = acc.institutionName,
                        externalId = extId,
                        linkedGoalId = existing?.linkedGoalId,
                        note = acc.subtype,
                        updatedAt = syncedAt,
                        active = true,
                    ),
                )
                runCatching {
                    openFinanceRepository.upsertEntityMetadata(
                        OpenFinanceEntityMetadata(
                            entityKind = OpenFinanceEntityKind.RESERVE,
                            entityId = reserveId,
                            externalId = acc.id,
                            institutionName = acc.institutionName,
                            accountName = acc.name,
                            accountNumber = acc.number,
                            operationType = acc.subtype,
                            syncedAtIso = syncedAt.toString(),
                        ),
                    )
                }
            }
        }
        persistReserveItemIds(reserveItemIdsByExtId)
    }

    private suspend fun loadReserveItemIds(): Map<String, String> {
        val raw = settingsRepository.getString(KEY_RESERVE_ITEM_IDS_JSON) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
    }

    private suspend fun persistReserveItemIds(mapping: Map<String, String>) {
        settingsRepository.setString(KEY_RESERVE_ITEM_IDS_JSON, json.encodeToString(mapping))
    }

    private suspend fun loadIgnoredReserveExternalIds(): Set<String> {
        val raw = settingsRepository.getString(KEY_IGNORED_RESERVES_JSON) ?: return emptySet()
        return runCatching { json.decodeFromString<Set<String>>(raw) }.getOrDefault(emptySet())
    }

    private suspend fun persistIgnoredReserveExternalIds(ids: Set<String>) {
        settingsRepository.setString(KEY_IGNORED_RESERVES_JSON, json.encodeToString(ids))
    }

    private suspend fun loadItemOverrides(): Map<String, StoredItemBrandOverride> {
        val raw = settingsRepository.getString(KEY_ITEM_OVERRIDES_JSON) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, StoredItemBrandOverride>>(raw) }.getOrDefault(emptyMap())
    }

    private suspend fun persistItemOverrides(overrides: Map<String, StoredItemBrandOverride>) {
        settingsRepository.setString(KEY_ITEM_OVERRIDES_JSON, json.encodeToString(overrides))
    }

    private fun guessCreditCardId(
        account: OpenFinanceAccount,
        cards: List<CreditCard>,
        claimedCardIds: Set<String> = emptySet(),
    ): String? {
        val unclaimed = cards.filter { it.id !in claimedCardIds }
        if (unclaimed.isEmpty()) return null
        val instNorm = normalizeTransactionText(account.institutionName)
        val nameNorm = normalizeTransactionText(account.name)
        val fullNorm = normalizeTransactionText("${account.institutionName} ${account.name}")
        val last4 = account.number?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.length == 4 }

        // 1. Exact last-4 digits match (strongest identifier across multiple cards from the same bank)
        if (last4 != null) {
            unclaimed.firstOrNull { it.name.contains(last4) }?.let { return it.id }
        }
        // 2. Exact full or product name match
        unclaimed.firstOrNull { card ->
            val cardNorm = normalizeTransactionText(card.name)
            cardNorm.isNotBlank() && (cardNorm == fullNorm || cardNorm == nameNorm)
        }?.let { return it.id }
        // 3. Product-specific substring match when account.name carries a distinctive product label
        //    (prevents "Itaú Click" colliding with "CARTAO LUIZA", or "Nubank platinum" with "Nubank gold")
        val isGenericAccountName =
            nameNorm.isBlank() ||
                nameNorm == instNorm ||
                nameNorm == "cartao" ||
                nameNorm == "cartao de credito" ||
                nameNorm == "credit card"
        if (!isGenericAccountName) {
            unclaimed.firstOrNull { card ->
                val cardNorm = normalizeTransactionText(card.name)
                cardNorm.isNotBlank() &&
                    cardNorm != instNorm &&
                    (cardNorm.contains(nameNorm) || nameNorm.contains(cardNorm))
            }?.let { return it.id }
        }
        // 4. Only fall back to bare bank name if the user manually created a generic card literally named
        //    after the bank (e.g. "Nubank" or "Itaú") — never collide two product-named cards.
        return unclaimed.firstOrNull { card ->
            val cardNorm = normalizeTransactionText(card.name)
            cardNorm.isNotBlank() && instNorm.isNotBlank() && cardNorm == instNorm
        }?.id
    }

    private suspend fun persistAccounts(accounts: List<OpenFinanceAccount>) {
        val encoded =
            json.encodeToString(
                accounts.map { account ->
                    StoredOpenFinanceAccount(
                        id = account.id,
                        itemId = account.itemId,
                        institutionName = account.institutionName,
                        name = account.name,
                        number = account.number,
                        type = account.type.name,
                        subtype = account.subtype,
                        balanceCents = account.balanceCents,
                        currencyCode = account.currencyCode,
                        enabled = account.enabled,
                        mappedCreditCardId = account.mappedCreditCardId,
                        creditClosingDay = account.creditClosingDay,
                        creditDueDay = account.creditDueDay,
                        creditLimitCents = account.creditLimitCents,
                        availableCreditLimitCents = account.availableCreditLimitCents,
                        autoInvestedBalanceCents = account.autoInvestedBalanceCents,
                        ownerName = account.ownerName,
                        ownerTaxNumber = account.ownerTaxNumber,
                    )
                },
            )
        settingsRepository.setString(KEY_ACCOUNTS_JSON, encoded)
    }

    private fun decodeAccounts(raw: String?): List<OpenFinanceAccount> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<StoredOpenFinanceAccount>>(raw).map { stored ->
                OpenFinanceAccount(
                    id = stored.id,
                    itemId = stored.itemId,
                    institutionName = stored.institutionName,
                    name = stored.name,
                    number = stored.number,
                    type = runCatching { OpenFinanceAccountType.valueOf(stored.type) }.getOrDefault(OpenFinanceAccountType.BANK),
                    subtype = stored.subtype,
                    balanceCents = stored.balanceCents,
                    currencyCode = stored.currencyCode,
                    enabled = stored.enabled,
                    mappedCreditCardId = stored.mappedCreditCardId,
                    creditClosingDay = stored.creditClosingDay,
                    creditDueDay = stored.creditDueDay,
                    creditLimitCents = stored.creditLimitCents,
                    availableCreditLimitCents = stored.availableCreditLimitCents,
                    autoInvestedBalanceCents = stored.autoInvestedBalanceCents,
                    ownerName = stored.ownerName,
                    ownerTaxNumber = stored.ownerTaxNumber,
                )
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun persistItems(items: List<OpenFinanceItemInfo>) {
        val encoded =
            json.encodeToString(
                items.map { item ->
                    StoredOpenFinanceItem(
                        itemId = item.itemId,
                        institutionName = item.institutionName,
                        status = item.status,
                        lastUpdatedAtIso = item.lastUpdatedAtIso,
                        brandId = item.brandId,
                        customLabel = item.customLabel,
                    )
                },
            )
        settingsRepository.setString(KEY_ITEMS_JSON, encoded)
    }

    private fun decodeItems(raw: String?): List<OpenFinanceItemInfo> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<StoredOpenFinanceItem>>(raw).map { stored ->
                OpenFinanceItemInfo(
                    itemId = stored.itemId,
                    institutionName = stored.institutionName,
                    status = stored.status,
                    lastUpdatedAtIso = stored.lastUpdatedAtIso,
                    brandId = stored.brandId,
                    customLabel = stored.customLabel,
                )
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun persistCreditBills(bills: List<OpenFinanceCreditBill>) {
        val encoded =
            json.encodeToString(
                bills.map { bill ->
                    StoredOpenFinanceCreditBill(
                        id = bill.id,
                        accountId = bill.accountId,
                        dueDate = bill.dueDate.toString(),
                        closingDate = bill.closingDate?.toString(),
                        totalAmountCents = bill.totalAmountCents,
                        minimumPaymentCents = bill.minimumPaymentCents,
                        payments =
                            bill.payments.map { p ->
                                StoredOpenFinanceCreditBillPayment(
                                    paymentDate = p.paymentDate.toString(),
                                    amountCents = p.amountCents,
                                    valueType = p.valueType,
                                )
                            },
                    )
                },
            )
        settingsRepository.setString(KEY_CREDIT_BILLS_JSON, encoded)
    }

    private fun decodeCreditBills(raw: String?): List<OpenFinanceCreditBill> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<StoredOpenFinanceCreditBill>>(raw).mapNotNull { stored ->
                val due = runCatching { LocalDate.parse(stored.dueDate) }.getOrNull() ?: return@mapNotNull null
                val close = stored.closingDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val payments =
                    stored.payments.mapNotNull { p ->
                        val pDate = runCatching { LocalDate.parse(p.paymentDate) }.getOrNull() ?: return@mapNotNull null
                        OpenFinanceCreditBillPayment(
                            paymentDate = pDate,
                            amountCents = p.amountCents,
                            valueType = p.valueType,
                        )
                    }
                OpenFinanceCreditBill(
                    id = stored.id,
                    accountId = stored.accountId,
                    dueDate = due,
                    closingDate = close,
                    totalAmountCents = stored.totalAmountCents,
                    minimumPaymentCents = stored.minimumPaymentCents,
                    payments = payments,
                )
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun emitActivityNotificationsIfNeeded(
        isIncrementalSync: Boolean,
        reviewItems: List<OpenFinanceReviewItem>,
        enabledAccounts: List<OpenFinanceAccount>,
        accountsById: Map<String, OpenFinanceAccount>,
        previousBankBalancesByAccountId: Map<String, Long>,
        today: LocalDate,
    ) {
        if (!isIncrementalSync) return
        val notifiedIds = loadNotifiedEventIds()
        val notifiedSet = notifiedIds.toMutableSet()
        val recentCutoff = today.minus(DatePeriod(days = ACTIVITY_RECENT_LOOKBACK_DAYS))
        val importedTargetsByExternalId = openFinanceRepository.listImportedTargetsByProvider(provider.id)
        val events = mutableListOf<OpenFinanceActivityEvent>()
        val accountsWithBalanceExplained = mutableSetOf<String>()

        reviewItems
            .filter { it.isInternalTransfer && it.transaction.direction == OpenFinanceDirection.CREDIT }
            .forEach { accountsWithBalanceExplained += it.transaction.accountId }

        reviewItems.forEach { item ->
            val tx = item.transaction
            val effectiveActivityDate = tx.purchaseDate ?: tx.date
            if (effectiveActivityDate < recentCutoff) return@forEach
            val account = accountsById[tx.accountId]
            val institution =
                account?.institutionName?.takeIf(String::isNotBlank)
                    ?: tx.institutionName.ifBlank { "Open Finance" }

            when {
                item.selected -> {
                    val eventId = "tx:${tx.externalId}"
                    if (eventId in notifiedSet) return@forEach
                    val kind =
                        when (item.kind) {
                            StatementRowKind.REFUND -> OpenFinanceActivityEventKind.REFUND
                            StatementRowKind.INCOME -> OpenFinanceActivityEventKind.INCOME
                            StatementRowKind.EXPENSE ->
                                if (
                                    item.paymentMethod == PaymentMethod.PIX ||
                                    item.paymentMethod == PaymentMethod.TRANSFER
                                ) {
                                    OpenFinanceActivityEventKind.TRANSFER_OUT
                                } else {
                                    OpenFinanceActivityEventKind.EXPENSE
                                }
                        }
                    val attachBalance =
                        if (
                            kind == OpenFinanceActivityEventKind.INCOME ||
                            kind == OpenFinanceActivityEventKind.REFUND
                        ) {
                            accountsWithBalanceExplained += tx.accountId
                            account?.takeIf { it.type == OpenFinanceAccountType.BANK }?.balanceCents
                        } else {
                            null
                        }
                    val importedTarget = importedTargetsByExternalId[tx.externalId]
                    val resolvedTargetKind =
                        when (importedTarget?.first) {
                            "EXPENSE" -> OpenFinanceEntityKind.EXPENSE
                            "INCOME" -> OpenFinanceEntityKind.INCOME
                            else -> null
                        }
                    val resolvedTargetId = importedTarget?.second
                    val storedDate =
                        when (resolvedTargetKind) {
                            OpenFinanceEntityKind.EXPENSE ->
                                resolvedTargetId?.let { expenseRepository.getById(it)?.occurredAt }
                            OpenFinanceEntityKind.INCOME ->
                                resolvedTargetId?.let { incomeRepository.getById(it)?.receivedAt }
                            else -> null
                        }
                    events +=
                        OpenFinanceActivityEvent(
                            id = eventId,
                            kind = kind,
                            title = tx.description,
                            institutionName = institution,
                            amountCents = tx.amountCents,
                            paymentMethod = item.paymentMethod,
                            occurredAt = storedDate ?: effectiveActivityDate,
                            newBalanceCents = attachBalance,
                            targetKind = resolvedTargetKind,
                            targetId = resolvedTargetId,
                        )
                    notifiedSet += eventId
                    notifiedIds += eventId
                }

                item.isInternalTransfer && tx.direction == OpenFinanceDirection.DEBIT -> {
                    val eventId = "xfer:${tx.externalId}"
                    if (eventId in notifiedSet) return@forEach
                    accountsWithBalanceExplained += tx.accountId
                    events +=
                        OpenFinanceActivityEvent(
                            id = eventId,
                            kind = OpenFinanceActivityEventKind.INTERNAL_TRANSFER,
                            title = tx.description,
                            institutionName = institution,
                            amountCents = tx.amountCents,
                            paymentMethod = PaymentMethod.TRANSFER,
                            occurredAt = effectiveActivityDate,
                        )
                    notifiedSet += eventId
                    notifiedIds += eventId
                }
            }
        }

        enabledAccounts
            .filter { it.type == OpenFinanceAccountType.BANK && it.balanceCents != null }
            .forEach { acc ->
                val prevBalance = previousBankBalancesByAccountId[acc.id] ?: return@forEach
                val newBalance = acc.balanceCents ?: return@forEach
                val delta = newBalance - prevBalance
                if (delta < MIN_BALANCE_INCREASE_ALERT_CENTS) return@forEach
                if (acc.id in accountsWithBalanceExplained) return@forEach
                val eventId = "bal:${acc.id}:$newBalance"
                if (eventId in notifiedSet) return@forEach
                events +=
                    OpenFinanceActivityEvent(
                        id = eventId,
                        kind = OpenFinanceActivityEventKind.BALANCE_INCREASE,
                        title = acc.name,
                        institutionName = acc.institutionName.ifBlank { acc.name },
                        amountCents = delta,
                        occurredAt = today,
                        newBalanceCents = newBalance,
                    )
                notifiedSet += eventId
                notifiedIds += eventId
            }

        if (events.isEmpty()) return
        persistNotifiedEventIds(notifiedIds.takeLast(MAX_NOTIFIED_EVENT_IDS))
        val openFinanceNotifEnabled =
            settingsRepository.getString(
                com.samluiz.gyst.domain.service.NotificationSettingKeys.OPEN_FINANCE_ACTIVITY,
            ) != "false"
        if (!openFinanceNotifEnabled) return
        runCatching { activityNotifier.notifyEvents(events) }
            .onFailure { err ->
                AppLogger.w(TAG, "Open Finance activity notification skipped: ${err.message}")
            }
    }

    private suspend fun loadNotifiedEventIds(): MutableList<String> {
        val raw = settingsRepository.getString(KEY_NOTIFIED_EVENT_IDS).orEmpty()
        if (raw.isBlank()) return mutableListOf()
        return runCatching { json.decodeFromString<List<String>>(raw).toMutableList() }
            .getOrElse { mutableListOf() }
    }

    private suspend fun persistNotifiedEventIds(ids: List<String>) {
        settingsRepository.setString(KEY_NOTIFIED_EVENT_IDS, json.encodeToString(ids))
    }

    internal companion object {
        const val TAG = "OpenFinanceSync"
        const val SECRET_SLOT = "open_finance_pluggy_secret"
        const val API_KEY_TTL_SECONDS = 90L * 60L
        const val KEY_CLIENT_ID = "openfinance.pluggy.client_id"
        const val KEY_ITEM_IDS = "openfinance.pluggy.item_ids"
        const val KEY_AUTO_IMPORT_DIRECT = "openfinance.auto_import_direct"
        const val KEY_LIVE_AUTO_SYNC = "openfinance.live_auto_sync"
        const val KEY_LAST_SYNCED_AT = "openfinance.last_synced_at"
        const val KEY_LAST_UPSTREAM_REFRESH_EPOCH_SEC = "openfinance.last_upstream_refresh_epoch_sec"
        const val KEY_NOTIFIED_EVENT_IDS = "openfinance.notified_event_ids_json"
        const val KEY_ITEMS_JSON = "openfinance.items_json"
        const val KEY_ACCOUNTS_JSON = "openfinance.accounts_json"
        const val KEY_CREDIT_BILLS_JSON = "openfinance.credit_bills_json"
        const val KEY_ITEM_OVERRIDES_JSON = "openfinance.item_overrides_json"
        const val KEY_IGNORED_RESERVES_JSON = "openfinance.ignored_reserves_json"
        const val KEY_RESERVE_ITEM_IDS_JSON = "openfinance.reserve_item_ids_json"
        const val KEY_CLEANUP_VERSION = "openfinance.cleanup_version"
        const val CURRENT_CLEANUP_VERSION = "v381"
        val TRUNCATED_TRAILING_PREPOSITION_REGEX = Regex("\\b(de|da|do|das|dos|para|em)$", RegexOption.IGNORE_CASE)
        const val LOOKBACK_OVERLAP_DAYS = 10
        const val CREDIT_INSTALLMENT_LOOKBACK_DAYS = 45
        const val CREDIT_INSTALLMENT_LOOKAHEAD_DAYS = 45
        const val BANK_SCHEDULED_LOOKAHEAD_DAYS = 7
        const val ESSENTIAL_BILL_LOOKBACK_DAYS = 90
        const val MIN_ESSENTIAL_BILL_CENTS = 2_000L
        const val UPSTREAM_REFRESH_INTERVAL_SECONDS = 15L * 60L
        const val ACTIVITY_RECENT_LOOKBACK_DAYS = 7
        const val MIN_BALANCE_INCREASE_ALERT_CENTS = 100L
        const val MAX_NOTIFIED_EVENT_IDS = 250

        internal fun mergeCreditBillPreservingPayments(
            existing: OpenFinanceCreditBill?,
            incoming: OpenFinanceCreditBill,
        ): OpenFinanceCreditBill {
            if (existing == null) return incoming
            if (incoming.payments.isEmpty() && existing.payments.isNotEmpty()) {
                return incoming.copy(payments = existing.payments)
            }
            if (existing.payments.isEmpty()) return incoming
            val mergedPayments = incoming.payments.toMutableList()
            existing.payments.forEach { prev ->
                val alreadyPresent =
                    mergedPayments.any { cur ->
                        kotlin.math.abs(cur.paymentDate.toEpochDays() - prev.paymentDate.toEpochDays()) <= 2 &&
                            kotlin.math.abs(cur.amountCents - prev.amountCents) <= 100L
                    }
                if (!alreadyPresent) {
                    mergedPayments += prev
                }
            }
            return incoming.copy(payments = mergedPayments.sortedBy { it.paymentDate })
        }

        internal fun enrichCreditBillsWithCardPaymentTransactions(
            bills: List<OpenFinanceCreditBill>,
            transactions: List<OpenFinanceTransaction>,
            hasConnectedCredit: Boolean,
        ): List<OpenFinanceCreditBill> {
            if (bills.isEmpty() || transactions.isEmpty()) return bills
            val paymentTxsByAccount =
                transactions
                    .filter { tx ->
                        tx.accountType == OpenFinanceAccountType.CREDIT &&
                            tx.direction == OpenFinanceDirection.CREDIT &&
                            kotlin.math.abs(tx.amountCents) > 0L &&
                            OpenFinanceTransactionMapper.isInvoicePaymentNoise(
                                tx = tx,
                                isCreditAccount = true,
                                hasConnectedCreditCard = hasConnectedCredit,
                            )
                    }
                    .groupBy { it.accountId }
            if (paymentTxsByAccount.isEmpty()) return bills

            val mutableBills = bills.toMutableList()
            paymentTxsByAccount.forEach { (accountId, paymentTxs) ->
                val accountIndices = mutableBills.indices.filter { mutableBills[it].accountId == accountId }
                if (accountIndices.isEmpty()) return@forEach
                paymentTxs.forEach { tx ->
                    val amountCents = kotlin.math.abs(tx.amountCents)
                    val candidates =
                        accountIndices.filter { idx ->
                            val bill = mutableBills[idx]
                            val closing = bill.closingDate ?: bill.dueDate.minus(DatePeriod(days = 7))
                            val winStart = closing.minus(DatePeriod(days = 10))
                            val winEnd = bill.dueDate.plus(DatePeriod(days = 10))
                            tx.date >= winStart && tx.date <= winEnd
                        }
                    val bestIdx =
                        candidates
                            .sortedWith(
                                compareBy<Int>(
                                    { idx ->
                                        val billAmt = mutableBills[idx].totalAmountCents
                                        if (billAmt > 0L && kotlin.math.abs(billAmt - amountCents) <= (billAmt * 15L) / 100L) 0 else 1
                                    },
                                    { idx -> kotlin.math.abs(mutableBills[idx].dueDate.toEpochDays() - tx.date.toEpochDays()) },
                                ),
                            )
                            .firstOrNull()
                            ?: return@forEach
                    val target = mutableBills[bestIdx]
                    val alreadyRecorded =
                        accountIndices.any { idx ->
                            mutableBills[idx].payments.any { p ->
                                kotlin.math.abs(p.paymentDate.toEpochDays() - tx.date.toEpochDays()) <= 3 &&
                                    kotlin.math.abs(p.amountCents - amountCents) <= 100L
                            }
                        }
                    if (!alreadyRecorded) {
                        val synthetic =
                            OpenFinanceCreditBillPayment(
                                paymentDate = tx.date,
                                amountCents = amountCents,
                                valueType = "TX_PAYMENT",
                            )
                        mutableBills[bestIdx] = target.copy(payments = (target.payments + synthetic).sortedBy { it.paymentDate })
                    }
                }
            }
            return mutableBills
        }
    }
}

@Serializable
private data class StoredOpenFinanceCreditBillPayment(
    val paymentDate: String,
    val amountCents: Long,
    val valueType: String? = null,
)

@Serializable
private data class StoredOpenFinanceCreditBill(
    val id: String,
    val accountId: String,
    val dueDate: String,
    val closingDate: String? = null,
    val totalAmountCents: Long,
    val minimumPaymentCents: Long? = null,
    val payments: List<StoredOpenFinanceCreditBillPayment> = emptyList(),
)

@Serializable
private data class StoredItemBrandOverride(
    val label: String? = null,
    val brandId: String? = null,
)

@Serializable
private data class StoredOpenFinanceItem(
    val itemId: String,
    val institutionName: String,
    val status: String,
    val lastUpdatedAtIso: String? = null,
    val brandId: String? = null,
    val customLabel: String? = null,
)

@Serializable
private data class StoredOpenFinanceAccount(
    val id: String,
    val itemId: String,
    val institutionName: String,
    val name: String,
    val number: String? = null,
    val type: String,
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
