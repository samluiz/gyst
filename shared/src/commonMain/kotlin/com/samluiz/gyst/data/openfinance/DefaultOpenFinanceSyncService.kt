package com.samluiz.gyst.data.openfinance

import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.RecurrenceType
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceConfig
import com.samluiz.gyst.domain.openfinance.OpenFinanceErrorCode
import com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo
import com.samluiz.gyst.domain.openfinance.OpenFinanceProvider
import com.samluiz.gyst.domain.openfinance.OpenFinanceProviderException
import com.samluiz.gyst.domain.openfinance.OpenFinanceRepository
import com.samluiz.gyst.domain.openfinance.OpenFinanceReviewItem
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncState
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncSummary
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import com.samluiz.gyst.domain.openfinance.parseOpenFinanceItemIds
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.CreditCardRepository
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.repository.InstallmentRepository
import com.samluiz.gyst.domain.repository.ScheduleRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.repository.SubscriptionRepository
import com.samluiz.gyst.domain.service.AdvisorSecretStore
import com.samluiz.gyst.domain.usecase.id
import com.samluiz.gyst.domain.usecase.monthBounds
import com.samluiz.gyst.logging.AppLogger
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
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
                val activeCards = creditCardRepository.listActive()
                val discoveredItems = mutableListOf<OpenFinanceItemInfo>()
                val discovered = mutableListOf<OpenFinanceAccount>()
                for (itemId in cleanedItems) {
                    val item = provider.fetchItem(apiKey, itemId)
                    discoveredItems += item
                    val accounts = provider.fetchAccounts(apiKey, item)
                    accounts
                        .filter { it.type == OpenFinanceAccountType.BANK || it.type == OpenFinanceAccountType.CREDIT }
                        .forEach { account ->
                            val previous = existingById[account.id]
                            val autoCardId =
                                previous?.mappedCreditCardId
                                    ?: if (account.type == OpenFinanceAccountType.CREDIT) {
                                        guessCreditCardId(account, activeCards)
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

    override suspend fun clearCredentials() {
        mutex.withLock {
            cachedApiKey = null
            cachedApiKeyExpiresAtEpochSeconds = 0L
            runCatching { secretStore.clearApiKey(SECRET_SLOT) }
            settingsRepository.setString(KEY_CLIENT_ID, "")
            settingsRepository.setString(KEY_ITEM_IDS, "")
            settingsRepository.setString(KEY_ITEMS_JSON, "")
            settingsRepository.setString(KEY_ACCOUNTS_JSON, "")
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
        return syncNow(forceRefreshUpstream = false, fullHistory = false, silent = true)
    }

    override suspend fun rebuildLedgerFromOpenFinance(): Boolean {
        val configured = mutableState.value.config.isConfigured
        if (!configured) {
            mutableState.update { it.copy(lastErrorCode = OpenFinanceErrorCode.NOT_CONFIGURED) }
            return false
        }
        mutex.withLock {
            openFinanceRepository.clearLedgerForOpenFinanceRebuild()
            settingsRepository.setString(KEY_LAST_SYNCED_AT, "")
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
                val refreshedItems = mutableListOf<OpenFinanceItemInfo>()
                val refreshedAccounts = mutableListOf<OpenFinanceAccount>()
                val existingById = accounts.associateBy { it.id }
                val activeCards = creditCardRepository.listActive()
                config.itemIds.forEach { itemId ->
                    runCatching {
                        val item = provider.fetchItem(apiKey, itemId)
                        refreshedItems += item
                        provider
                            .fetchAccounts(apiKey, item)
                            .filter { it.type == OpenFinanceAccountType.BANK || it.type == OpenFinanceAccountType.CREDIT }
                            .forEach { account ->
                                val previous = existingById[account.id]
                                refreshedAccounts +=
                                    account.copy(
                                        enabled = previous?.enabled ?: true,
                                        mappedCreditCardId =
                                            previous?.mappedCreditCardId
                                                ?: if (account.type == OpenFinanceAccountType.CREDIT) {
                                                    guessCreditCardId(account, activeCards)
                                                } else {
                                                    null
                                                },
                                    )
                            }
                    }.onFailure { err ->
                        AppLogger.w(TAG, "Item health/balance refresh skipped for $itemId: ${err.message}")
                    }
                }
                if (refreshedItems.isNotEmpty()) {
                    persistItems(refreshedItems)
                }
                if (refreshedAccounts.isNotEmpty()) {
                    accounts = refreshedAccounts
                    persistAccounts(accounts)
                }
                val resolvedItems = if (refreshedItems.isNotEmpty()) refreshedItems else current.items

                val enabledAccounts = accounts.filter { it.enabled }
                if (enabledAccounts.isEmpty()) {
                    mutableState.update { it.copy(isSyncing = false, accounts = accounts) }
                    return@withLock true
                }

                val today = now().toLocalDateTime(TimeZone.currentSystemDefault()).date
                val fromDate =
                    if (fullHistory) {
                        null
                    } else {
                        computeLookbackStartDate(today, current.lastSyncedAtIso, config.lookbackDays)
                    }
                val rawTransactions =
                    enabledAccounts.flatMap { account ->
                        provider.fetchTransactions(
                            apiKey = apiKey,
                            account = account,
                            fromDate = fromDate,
                            toDate = today,
                        )
                    }

                val alreadyImported = openFinanceRepository.listImportedExternalIds(provider.id)
                val categories = categoryRepository.list()
                val monthsToCheck =
                    buildSet {
                        add(YearMonth.fromDate(today))
                        fromDate?.let { add(YearMonth.fromDate(it)) }
                        rawTransactions.forEach { tx ->
                            val ym = YearMonth.fromDate(tx.date)
                            add(ym)
                            add(ym.plusMonths(-1))
                        }
                    }
                val existingExpenses = monthsToCheck.flatMap { expenseRepository.byMonth(it) }
                val existingIncomes = monthsToCheck.flatMap { incomeRepository.byMonth(it) }
                val hasConnectedCredit = enabledAccounts.any { it.type == OpenFinanceAccountType.CREDIT }

                val dueSchedules =
                    scheduleRepository?.let { repo ->
                        monthsToCheck.flatMap { ym ->
                            val (start, end) = monthBounds(ym)
                            repo.byDateRange(start, end)
                        }
                    }.orEmpty()
                val commitmentNamesByRefId =
                    buildMap {
                        subscriptionRepository?.list().orEmpty().forEach { put(it.id, it.name) }
                        installmentRepository?.list().orEmpty().forEach { put(it.id, it.name) }
                    }

                val reviewItems =
                    OpenFinanceTransactionMapper.buildReviewItems(
                        transactions = rawTransactions,
                        accountsById = enabledAccounts.associateBy { it.id },
                        alreadyImportedExternalIds = alreadyImported,
                        existingExpenses = existingExpenses,
                        existingIncomes = existingIncomes,
                        categories = categories,
                        hasConnectedCreditCard = hasConnectedCredit,
                        dueScheduleItems = dueSchedules,
                        commitmentNamesByRefId = commitmentNamesByRefId,
                    )

                val syncedAt = now()
                val syncedAtIso = syncedAt.toString()
                settingsRepository.setString(KEY_LAST_SYNCED_AT, syncedAtIso)

                if (config.autoImportWithoutReview) {
                    val summary = persistReviewItems(reviewItems, syncedAt)
                    mutableState.update {
                        it.copy(
                            items = resolvedItems,
                            accounts = accounts,
                            pendingReview = emptyList(),
                            isSyncing = false,
                            lastSyncedAtIso = syncedAtIso,
                            lastSummary = summary,
                            lastErrorCode = null,
                            lastErrorDetail = null,
                        )
                    }
                    if (summary.importedExpenses + summary.importedIncomes > 0) {
                        mutableImportRevision.update { it + 1L }
                    }
                } else {
                    mutableState.update {
                        it.copy(
                            items = resolvedItems,
                            accounts = accounts,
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
            val summary = persistReviewItems(items, importedAt)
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
    ): OpenFinanceSyncSummary {
        val fallbackCategoryId = categoryRepository.list().firstOrNull()?.id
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
                            merchant = tx.description,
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
        // Overlap 5 days to catch delayed credit card settlements; externalId guarantees idempotency.
        val overlapped = lastDate.minus(DatePeriod(days = 5))
        return if (overlapped > fallback) overlapped else fallback
    }

    private fun guessCreditCardId(
        account: OpenFinanceAccount,
        cards: List<CreditCard>,
    ): String? {
        if (cards.isEmpty()) return null
        val instNorm = normalizeTransactionText(account.institutionName)
        val nameNorm = normalizeTransactionText(account.name)
        return cards.firstOrNull { card ->
            val cardNorm = normalizeTransactionText(card.name)
            cardNorm.isNotBlank() &&
                (
                    instNorm.contains(cardNorm) ||
                        cardNorm.contains(instNorm) ||
                        nameNorm.contains(cardNorm) ||
                        cardNorm.contains(nameNorm)
                )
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
                        balanceCents = account.balanceCents,
                        currencyCode = account.currencyCode,
                        enabled = account.enabled,
                        mappedCreditCardId = account.mappedCreditCardId,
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
                    balanceCents = stored.balanceCents,
                    currencyCode = stored.currencyCode,
                    enabled = stored.enabled,
                    mappedCreditCardId = stored.mappedCreditCardId,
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
                )
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val TAG = "OpenFinanceSync"
        const val SECRET_SLOT = "open_finance_pluggy_secret"
        const val API_KEY_TTL_SECONDS = 90L * 60L
        const val KEY_CLIENT_ID = "openfinance.pluggy.client_id"
        const val KEY_ITEM_IDS = "openfinance.pluggy.item_ids"
        const val KEY_AUTO_IMPORT_DIRECT = "openfinance.auto_import_direct"
        const val KEY_LIVE_AUTO_SYNC = "openfinance.live_auto_sync"
        const val KEY_LAST_SYNCED_AT = "openfinance.last_synced_at"
        const val KEY_ITEMS_JSON = "openfinance.items_json"
        const val KEY_ACCOUNTS_JSON = "openfinance.accounts_json"
    }
}

@Serializable
private data class StoredOpenFinanceItem(
    val itemId: String,
    val institutionName: String,
    val status: String,
    val lastUpdatedAtIso: String? = null,
)

@Serializable
private data class StoredOpenFinanceAccount(
    val id: String,
    val itemId: String,
    val institutionName: String,
    val name: String,
    val number: String? = null,
    val type: String,
    val balanceCents: Long? = null,
    val currencyCode: String = "BRL",
    val enabled: Boolean = true,
    val mappedCreditCardId: String? = null,
)
