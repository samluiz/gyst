package com.samluiz.gyst.data.repository

import com.samluiz.gyst.db.Planned_income
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.repository.PlannedIncomeRepository
import kotlin.time.Instant

class SqlPlannedIncomeRepository(private val holder: DatabaseHolder) : PlannedIncomeRepository {
    override suspend fun upsert(item: PlannedIncome) {
        val safeDay = item.expectedDay.coerceIn(1, 31).toLong()
        val recurringFlag = if (item.recurringMonthly) 1L else 0L
        val activeFlag = if (item.active) 1L else 0L
        val startYm = item.startYearMonth.toString()
        val endYm = item.endYearMonth?.toString()
        val receivedCsv = item.receivedYearMonths.sorted().joinToString(",") { it.toString() }
        val overridesCsv =
            item.monthAmountOverrides.entries
                .sortedBy { it.key }
                .joinToString(",") { (ym, cents) -> "$ym=$cents" }
        val note = item.note?.trim()?.takeIf(String::isNotBlank)
        val createdAtIso = item.createdAt.toString()
        holder.withDatabase { db ->
            db.financeQueries.upsertPlannedIncome(
                name = item.name,
                amount_cents = item.amountCents,
                recurring_monthly = recurringFlag,
                expected_day = safeDay,
                start_year_month = startYm,
                end_year_month = endYm,
                received_year_months = receivedCsv,
                month_amount_overrides = overridesCsv,
                note = note,
                active = activeFlag,
                id = item.id,
                id_ = item.id,
                name_ = item.name,
                amount_cents_ = item.amountCents,
                recurring_monthly_ = recurringFlag,
                expected_day_ = safeDay,
                start_year_month_ = startYm,
                end_year_month_ = endYm,
                received_year_months_ = receivedCsv,
                month_amount_overrides_ = overridesCsv,
                note_ = note,
                active_ = activeFlag,
                created_at = createdAtIso,
            )
        }
    }

    override suspend fun delete(id: String) {
        holder.withDatabase { db ->
            db.financeQueries.deletePlannedIncome(id)
        }
    }

    override suspend fun findById(id: String): PlannedIncome? =
        holder.withDatabase { db ->
            db.financeQueries.selectPlannedIncomeById(id).executeAsOneOrNull()?.toModel()
        }

    override suspend fun list(): List<PlannedIncome> =
        holder.withDatabase { db ->
            db.financeQueries.selectAllPlannedIncomes().executeAsList().map { it.toModel() }
        }

    override suspend fun listActive(): List<PlannedIncome> =
        holder.withDatabase { db ->
            db.financeQueries.selectActivePlannedIncomes().executeAsList().map { it.toModel() }
        }

    private fun Planned_income.toModel(): PlannedIncome =
        PlannedIncome(
            id = id,
            name = name,
            amountCents = amount_cents,
            recurringMonthly = recurring_monthly == 1L,
            expectedDay = expected_day.toInt().coerceIn(1, 31),
            startYearMonth = YearMonth.parse(start_year_month),
            endYearMonth = end_year_month?.let { raw -> runCatching { YearMonth.parse(raw) }.getOrNull() },
            receivedYearMonths =
                received_year_months
                    .split(',')
                    .mapNotNull { raw -> raw.trim().takeIf(String::isNotBlank)?.let { runCatching { YearMonth.parse(it) }.getOrNull() } }
                    .toSet(),
            monthAmountOverrides =
                month_amount_overrides
                    .split(',')
                    .mapNotNull { entry ->
                        val parts = entry.trim().split('=')
                        if (parts.size != 2) return@mapNotNull null
                        val ym = runCatching { YearMonth.parse(parts[0].trim()) }.getOrNull() ?: return@mapNotNull null
                        val cents = parts[1].trim().toLongOrNull()?.takeIf { it >= 0L } ?: return@mapNotNull null
                        ym to cents
                    }
                    .toMap(),
            note = note?.takeIf(String::isNotBlank),
            active = active == 1L,
            createdAt = runCatching { Instant.parse(created_at) }.getOrElse { Instant.fromEpochMilliseconds(0L) },
        )
}
