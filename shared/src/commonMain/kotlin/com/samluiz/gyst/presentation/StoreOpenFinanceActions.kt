package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceSettingKeys
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.repository.ExpenseRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.DetectedOpenFinanceInstallment
import com.samluiz.gyst.domain.usecase.id

internal class StoreOpenFinanceActions(
    private val openFinanceSyncService: OpenFinanceSyncService?,
    private val settingsRepository: SettingsRepository,
    private val expenseRepository: ExpenseRepository,
    private val createInstallmentPlanUseCase: CreateInstallmentPlanUseCase,
    private val updateState: ((MainState) -> MainState) -> Unit,
    private val refresh: suspend (Boolean) -> Unit,
) {
    suspend fun setLedgerMode(mode: LedgerMode) {
        settingsRepository.setString(KEY_LEDGER_MODE, mode.name)
        updateState { it.copy(ledgerMode = mode) }
        if (mode == LedgerMode.OPEN_FINANCE) {
            val service = openFinanceSyncService ?: return
            service.setAutoImportWithoutReview(true)
            service.setLiveAutoSyncEnabled(true)
            if (service.state.value.config.isConfigured) {
                val isFirstSync = service.state.value.lastSyncedAtIso == null
                service.syncNow(forceRefreshUpstream = false, fullHistory = isFirstSync, silent = false)
            }
        }
    }

    suspend fun rebuildLedgerFromOpenFinance(successMessage: String) {
        val service = openFinanceSyncService ?: return
        settingsRepository.setString(KEY_LEDGER_MODE, LedgerMode.OPEN_FINANCE.name)
        updateState { it.copy(ledgerMode = LedgerMode.OPEN_FINANCE) }
        val ok = service.rebuildLedgerFromOpenFinance()
        if (ok) {
            refresh(false)
            updateState { it.copy(infoMessage = successMessage) }
        }
    }

    suspend fun syncOpenFinance(
        forceRefreshUpstream: Boolean,
        fullHistory: Boolean,
        successMessage: String?,
    ) {
        val service = openFinanceSyncService ?: return
        val ok =
            service.syncNow(
                forceRefreshUpstream = forceRefreshUpstream,
                fullHistory = fullHistory,
                silent = false,
            )
        if (ok && successMessage != null && service.state.value.pendingReview.isEmpty()) {
            updateState { it.copy(infoMessage = successMessage) }
        }
    }

    suspend fun setAutoImport(enabled: Boolean) {
        openFinanceSyncService?.setAutoImportWithoutReview(enabled)
    }

    suspend fun setLiveAutoSync(enabled: Boolean) {
        val service = openFinanceSyncService ?: return
        service.setLiveAutoSyncEnabled(enabled)
        if (enabled) {
            service.syncIfLiveEnabled(minIntervalSeconds = 0L)
        }
    }

    suspend fun applyBulkRecategorization(
        prompt: BulkRecategorizePrompt,
        successTemplate: String,
    ) {
        val updated =
            expenseRepository.updateCategoryForNormalizedMerchant(
                normalizedMerchant = prompt.normalizedMerchant,
                categoryId = prompt.newCategoryId,
            )
        updateState {
            it.copy(
                bulkRecategorizePrompt = null,
                infoMessage = if (updated > 0) successTemplate.replace("{count}", updated.toString()) else it.infoMessage,
            )
        }
        refresh(false)
    }

    suspend fun acceptDetectedInstallment(
        detected: DetectedOpenFinanceInstallment,
        successMessage: String,
    ) {
        createInstallmentPlanUseCase(
            InstallmentPlan(
                id = id("inst"),
                name = detected.name,
                totalInstallments = detected.totalInstallments,
                totalAmountCents = detected.monthlyAmountCents * detected.totalInstallments.toLong(),
                monthlyAmountCents = detected.monthlyAmountCents,
                startYearMonth = detected.startYearMonth,
                endYearMonth = detected.endYearMonth,
                categoryId = detected.categoryId,
                active = true,
            ),
        )
        updateState { it.copy(infoMessage = successMessage) }
        refresh(false)
    }

    companion object {
        const val KEY_LEDGER_MODE = OpenFinanceSettingKeys.LEDGER_MODE

        fun parseLedgerMode(raw: String?): LedgerMode =
            when (raw?.uppercase()) {
                LedgerMode.OPEN_FINANCE.name -> LedgerMode.OPEN_FINANCE
                else -> LedgerMode.MANUAL
            }
    }
}
