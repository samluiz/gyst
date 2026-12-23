package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.model.GoalCategory
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsGoal
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.repository.SavingsRepository
import kotlin.time.Instant

class SqlSavingsRepository(
    private val holder: DatabaseHolder,
) : SavingsRepository {
    override suspend fun listReserves(): List<SavingsReserve> =
        holder.withDatabase { db ->
            db.financeQueries.selectActiveSavingsReserves().executeAsList().map { row ->
                SavingsReserve(
                    id = row.id,
                    name = row.name,
                    kind = runCatching { ReserveKind.valueOf(row.kind) }.getOrDefault(ReserveKind.OTHER),
                    source = runCatching { ReserveSource.valueOf(row.source) }.getOrDefault(ReserveSource.MANUAL),
                    balanceCents = row.balance_cents,
                    institutionName = row.institution_name,
                    externalId = row.external_id,
                    linkedGoalId = row.linked_goal_id,
                    note = row.note,
                    ownerLabel = row.owner_label,
                    updatedAt = Instant.parse(row.updated_at),
                    active = row.active == 1L,
                )
            }
        }

    override suspend fun upsertReserve(reserve: SavingsReserve) {
        holder.withDatabase { db ->
            db.financeQueries.upsertSavingsReserve(
                name = reserve.name,
                kind = reserve.kind.name,
                source = reserve.source.name,
                balance_cents = reserve.balanceCents,
                institution_name = reserve.institutionName,
                external_id = reserve.externalId,
                linked_goal_id = reserve.linkedGoalId,
                note = reserve.note,
                owner_label = reserve.ownerLabel?.trim()?.takeIf(String::isNotBlank),
                updated_at = reserve.updatedAt.toString(),
                active = if (reserve.active) 1L else 0L,
                id = reserve.id,
                id_ = reserve.id,
                name_ = reserve.name,
                kind_ = reserve.kind.name,
                source_ = reserve.source.name,
                balance_cents_ = reserve.balanceCents,
                institution_name_ = reserve.institutionName,
                external_id_ = reserve.externalId,
                linked_goal_id_ = reserve.linkedGoalId,
                note_ = reserve.note,
                owner_label_ = reserve.ownerLabel?.trim()?.takeIf(String::isNotBlank),
                updated_at_ = reserve.updatedAt.toString(),
                active_ = if (reserve.active) 1L else 0L,
            )
        }
    }

    override suspend fun deleteReserve(id: String) {
        holder.withDatabase { db ->
            db.financeQueries.deleteSavingsReserve(id)
        }
    }

    override suspend fun findReserveByExternalId(externalId: String): SavingsReserve? =
        holder.withDatabase { db ->
            db.financeQueries.selectSavingsReserveByExternalId(externalId).executeAsOneOrNull()?.let { row ->
                SavingsReserve(
                    id = row.id,
                    name = row.name,
                    kind = runCatching { ReserveKind.valueOf(row.kind) }.getOrDefault(ReserveKind.OTHER),
                    source = runCatching { ReserveSource.valueOf(row.source) }.getOrDefault(ReserveSource.MANUAL),
                    balanceCents = row.balance_cents,
                    institutionName = row.institution_name,
                    externalId = row.external_id,
                    linkedGoalId = row.linked_goal_id,
                    note = row.note,
                    ownerLabel = row.owner_label,
                    updatedAt = Instant.parse(row.updated_at),
                    active = row.active == 1L,
                )
            }
        }

    override suspend fun listGoals(): List<SavingsGoal> =
        holder.withDatabase { db ->
            db.financeQueries.selectActiveSavingsGoals().executeAsList().map { row ->
                SavingsGoal(
                    id = row.id,
                    name = row.name,
                    category = runCatching { GoalCategory.valueOf(row.category) }.getOrDefault(GoalCategory.CUSTOM),
                    targetAmountCents = row.target_amount_cents,
                    allocatedCents = row.allocated_cents,
                    monthlyAllocationPercentBps = row.monthly_allocation_bps.toInt().coerceIn(0, 10_000),
                    targetMonth = row.target_month?.let { runCatching { YearMonth.parse(it) }.getOrNull() },
                    priority = row.priority.toInt(),
                    active = row.active == 1L,
                    createdAt = Instant.parse(row.created_at),
                )
            }
        }

    override suspend fun upsertGoal(goal: SavingsGoal) {
        holder.withDatabase { db ->
            db.financeQueries.upsertSavingsGoal(
                name = goal.name,
                category = goal.category.name,
                target_amount_cents = goal.targetAmountCents.coerceAtLeast(0L),
                allocated_cents = goal.allocatedCents.coerceAtLeast(0L),
                monthly_allocation_bps = goal.monthlyAllocationPercentBps.coerceIn(0, 10_000).toLong(),
                target_month = goal.targetMonth?.toString(),
                priority = goal.priority.toLong(),
                active = if (goal.active) 1L else 0L,
                created_at = goal.createdAt.toString(),
                id = goal.id,
                id_ = goal.id,
                name_ = goal.name,
                category_ = goal.category.name,
                target_amount_cents_ = goal.targetAmountCents.coerceAtLeast(0L),
                allocated_cents_ = goal.allocatedCents.coerceAtLeast(0L),
                monthly_allocation_bps_ = goal.monthlyAllocationPercentBps.coerceIn(0, 10_000).toLong(),
                target_month_ = goal.targetMonth?.toString(),
                priority_ = goal.priority.toLong(),
                active_ = if (goal.active) 1L else 0L,
                created_at_ = goal.createdAt.toString(),
            )
        }
    }

    override suspend fun deleteGoal(id: String) {
        holder.withDatabase { db ->
            db.financeQueries.deleteSavingsGoal(id)
        }
    }
}
