package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.model.NetWorthSnapshot
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.repository.NetWorthSnapshotRepository
import kotlin.time.Instant

class SqlNetWorthSnapshotRepository(
    private val holder: DatabaseHolder,
) : NetWorthSnapshotRepository {
    override suspend fun list(): List<NetWorthSnapshot> =
        holder.withDatabase { db ->
            db.financeQueries.selectAllNetWorthSnapshots().executeAsList().map(::toDomain)
        }

    override suspend fun getByYearMonth(yearMonth: YearMonth): NetWorthSnapshot? =
        holder.withDatabase { db ->
            db.financeQueries.selectNetWorthSnapshotByYearMonth(yearMonth.toString()).executeAsOneOrNull()?.let(::toDomain)
        }

    override suspend fun upsert(snapshot: NetWorthSnapshot) {
        holder.withDatabase { db ->
            db.financeQueries.upsertNetWorthSnapshot(
                year_month = snapshot.yearMonth.toString(),
                total_reserves_cents = snapshot.totalReservesCents,
                total_bank_balance_cents = snapshot.totalBankBalanceCents,
                remaining_installments_cents = snapshot.remainingInstallmentsCents,
                net_worth_cents = snapshot.netWorthCents,
                captured_at = snapshot.capturedAt.toString(),
            )
        }
    }

    override suspend fun delete(yearMonth: YearMonth) {
        holder.withDatabase { db ->
            db.financeQueries.deleteNetWorthSnapshot(yearMonth.toString())
        }
    }

    private fun toDomain(row: com.samluiz.gyst.db.Net_worth_snapshot): NetWorthSnapshot =
        NetWorthSnapshot(
            yearMonth = YearMonth.parse(row.year_month),
            totalReservesCents = row.total_reserves_cents,
            totalBankBalanceCents = row.total_bank_balance_cents,
            remainingInstallmentsCents = row.remaining_installments_cents,
            netWorthCents = row.net_worth_cents,
            capturedAt = Instant.parse(row.captured_at),
        )
}
