package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.FinanceSettingKeys
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.GoalCategory
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.repository.SavingsRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import com.samluiz.gyst.domain.usecase.CreateInstallmentPlanUseCase
import com.samluiz.gyst.domain.usecase.DetectedOpenFinanceInstallment
import com.samluiz.gyst.domain.usecase.DetectedRecurringBill
import com.samluiz.gyst.domain.usecase.UpsertSubscriptionUseCase
import com.samluiz.gyst.domain.usecase.id
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

internal class StoreSavingsActions(
    private val savingsRepository: SavingsRepository?,
    private val settingsRepository: SettingsRepository,
    private val openFinanceSyncService: OpenFinanceSyncService?,
    private val upsertSubscriptionUseCase: UpsertSubscriptionUseCase,
    private val createInstallmentPlanUseCase: CreateInstallmentPlanUseCase,
    private val getState: () -> MainState,
    private val updateState: ((MainState) -> MainState) -> Unit,
    private val refresh: suspend (Boolean) -> Unit,
) {
    suspend fun loadCycleConfig(): FinancialCycleConfig {
        val mode = BudgetCycleMode.fromId(settingsRepository.getString(KEY_CYCLE_MODE))
        val customDay = settingsRepository.getString(KEY_CYCLE_CUSTOM_DAY)?.toIntOrNull()?.coerceIn(1, 31) ?: 1
        return FinancialCycleConfig(mode = mode, customDay = customDay)
    }

    suspend fun setCycleConfig(
        mode: BudgetCycleMode,
        customDay: Int = 1,
        confirmationMessage: String? = null,
    ) {
        val safeDay = customDay.coerceIn(1, 31)
        settingsRepository.setString(KEY_CYCLE_MODE, mode.id)
        settingsRepository.setString(KEY_CYCLE_CUSTOM_DAY, safeDay.toString())
        val config = FinancialCycleConfig(mode = mode, customDay = safeDay)
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val targetCycle = FinancialCycle.cycleMonthForDate(today, config)
        updateState {
            it.copy(
                cycleConfig = config,
                currentMonth = targetCycle,
                infoMessage = confirmationMessage ?: it.infoMessage,
            )
        }
        refresh(false)
    }

    suspend fun upsertManualReserve(
        existingId: String?,
        name: String,
        kind: ReserveKind,
        balanceCents: Long,
        institutionName: String?,
        linkedGoalId: String?,
        note: String?,
    ) {
        val repo = savingsRepository ?: return
        val cleanName = name.trim().take(80)
        require(cleanName.isNotBlank()) { "Nome obrigatorio" }
        val existing = existingId?.let { idToFind -> repo.listReserves().firstOrNull { it.id == idToFind } }
        val reserve =
            SavingsReserve(
                id = existing?.id ?: id("res"),
                name = cleanName,
                kind = kind,
                source = existing?.source ?: ReserveSource.MANUAL,
                balanceCents = balanceCents.coerceAtLeast(0L),
                institutionName = institutionName?.trim()?.takeIf(String::isNotBlank),
                externalId = existing?.externalId,
                linkedGoalId = linkedGoalId?.takeIf(String::isNotBlank),
                note = note?.trim()?.takeIf(String::isNotBlank),
                updatedAt = Clock.System.now(),
                active = true,
            )
        repo.upsertReserve(reserve)
        refresh(false)
    }

    suspend fun linkReserveToGoal(
        reserveId: String,
        goalId: String?,
    ) {
        val repo = savingsRepository ?: return
        val existing = repo.listReserves().firstOrNull { it.id == reserveId } ?: return
        repo.upsertReserve(
            existing.copy(
                linkedGoalId = goalId?.takeIf(String::isNotBlank),
                updatedAt = Clock.System.now(),
            ),
        )
        refresh(false)
    }

    suspend fun deleteReserve(id: String) {
        savingsRepository?.deleteReserve(id)
        refresh(false)
    }

    suspend fun upsertGoal(
        existingId: String?,
        name: String,
        category: GoalCategory,
        targetAmountCents: Long,
        allocatedCents: Long,
        monthlyAllocationPercentBps: Int,
        targetMonth: YearMonth?,
    ) {
        val repo = savingsRepository ?: return
        val cleanName = name.trim().take(80)
        require(cleanName.isNotBlank()) { "Nome obrigatorio" }
        val existing = existingId?.let { idToFind -> repo.listGoals().firstOrNull { it.id == idToFind } }
        val goal =
            SavingsGoal(
                id = existing?.id ?: id("goal"),
                name = cleanName,
                category = category,
                targetAmountCents = targetAmountCents.coerceAtLeast(0L),
                allocatedCents = allocatedCents.coerceAtLeast(0L),
                monthlyAllocationPercentBps = monthlyAllocationPercentBps.coerceIn(0, 10_000),
                targetMonth = targetMonth,
                priority = existing?.priority ?: (getState().savingsGoals.size + 1),
                active = true,
                createdAt = existing?.createdAt ?: Clock.System.now(),
            )
        repo.upsertGoal(goal)
        refresh(false)
    }

    suspend fun contributeToGoal(
        goalId: String,
        deltaCents: Long,
    ) {
        if (deltaCents == 0L) return
        val repo = savingsRepository ?: return
        val existing = repo.listGoals().firstOrNull { it.id == goalId } ?: return
        val nextAllocated = (existing.allocatedCents + deltaCents).coerceAtLeast(0L)
        repo.upsertGoal(existing.copy(allocatedCents = nextAllocated))
        refresh(false)
    }

    suspend fun deleteGoal(id: String) {
        savingsRepository?.deleteGoal(id)
        refresh(false)
    }

    suspend fun acceptRecurringBill(
        bill: DetectedRecurringBill,
        successMessage: String,
    ) {
        val currentMonth = getState().currentMonth
        val sub =
            Subscription(
                id = id("sub"),
                name = bill.name.take(80),
                amountCents = bill.averageAmountCents,
                billingDay = bill.typicalDay.coerceIn(1, 28),
                categoryId = bill.categoryId,
                active = true,
                startYearMonth = currentMonth,
            )
        upsertSubscriptionUseCase(
            subscription = sub,
            monthsAhead = 24,
            scheduleStartYearMonth = currentMonth,
            persistSubscription = true,
        )
        updateState { it.copy(infoMessage = successMessage) }
        refresh(false)
    }

    suspend fun acceptAllDetectedInstallments(
        candidates: List<DetectedOpenFinanceInstallment>,
        successMessageTemplate: String,
    ) {
        if (candidates.isEmpty()) return
        candidates.forEach { candidate ->
            val totalCents = candidate.monthlyAmountCents * candidate.totalInstallments.toLong()
            createInstallmentPlanUseCase(
                com.samluiz.gyst.domain.model.InstallmentPlan(
                    id = id("inst"),
                    name = candidate.name.take(80),
                    totalInstallments = candidate.totalInstallments,
                    totalAmountCents = totalCents,
                    monthlyAmountCents = candidate.monthlyAmountCents,
                    startYearMonth = candidate.startYearMonth,
                    endYearMonth = candidate.endYearMonth,
                    categoryId = candidate.categoryId,
                    active = true,
                ),
            )
        }
        updateState {
            it.copy(
                infoMessage = successMessageTemplate.replace("{count}", candidates.size.toString()),
            )
        }
        refresh(false)
    }

    suspend fun setItemBrandOverride(
        itemId: String,
        label: String?,
        brandId: String?,
    ) {
        openFinanceSyncService?.setItemBrandOverride(itemId = itemId, label = label, brandId = brandId)
        refresh(false)
    }

    companion object {
        const val KEY_CYCLE_MODE = FinanceSettingKeys.CYCLE_MODE
        const val KEY_CYCLE_CUSTOM_DAY = FinanceSettingKeys.CYCLE_CUSTOM_DAY
        const val KEY_INCLUDE_REFUNDS_AS_INCOME = FinanceSettingKeys.INCLUDE_REFUNDS_AS_INCOME
    }
}
