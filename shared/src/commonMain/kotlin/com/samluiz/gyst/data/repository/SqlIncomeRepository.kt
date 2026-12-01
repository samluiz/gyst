package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.IncomeKind
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.repository.IncomeRepository
import com.samluiz.gyst.domain.usecase.monthBounds
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

class SqlIncomeRepository(private val holder: DatabaseHolder) : IncomeRepository {
    override suspend fun upsert(entry: IncomeEntry) {
        holder.withDatabase { db ->
            db.financeQueries.upsertIncomeEntry(
                received_at = entry.receivedAt.toString(),
                amount_cents = entry.amountCents,
                description = entry.description,
                kind = entry.kind.name,
                created_at = entry.createdAt.toString(),
                id = entry.id,
                id_ = entry.id,
                received_at_ = entry.receivedAt.toString(),
                amount_cents_ = entry.amountCents,
                description_ = entry.description,
                kind_ = entry.kind.name,
                created_at_ = entry.createdAt.toString(),
            )
        }
    }

    override suspend fun delete(id: String) {
        holder.withDatabase { db ->
            db.financeQueries.deleteIncomeEntry(id)
        }
    }

    override suspend fun getById(id: String): IncomeEntry? =
        holder.withDatabase { db ->
            db.financeQueries.selectIncomeEntryById(id).executeAsOneOrNull()?.let { row ->
                IncomeEntry(
                    id = row.id,
                    receivedAt = LocalDate.parse(row.received_at),
                    amountCents = row.amount_cents,
                    description = row.description,
                    kind = IncomeKind.valueOf(row.kind),
                    createdAt = Instant.parse(row.created_at),
                )
            }
        }

    override suspend fun listAll(): List<IncomeEntry> =
        holder.withDatabase { db ->
            db.financeQueries.selectAllIncomeEntries().executeAsList().map { row ->
                IncomeEntry(
                    id = row.id,
                    receivedAt = LocalDate.parse(row.received_at),
                    amountCents = row.amount_cents,
                    description = row.description,
                    kind = IncomeKind.valueOf(row.kind),
                    createdAt = Instant.parse(row.created_at),
                )
            }
        }

    override suspend fun byMonth(yearMonth: YearMonth): List<IncomeEntry> =
        holder.withDatabase { db ->
            val (from, to) = monthBounds(yearMonth)
            db.financeQueries.selectIncomeEntriesByMonth(
                fromDate = from.toString(),
                toDate = to.toString(),
            ).executeAsList().map { row ->
                IncomeEntry(
                    id = row.id,
                    receivedAt = LocalDate.parse(row.received_at),
                    amountCents = row.amount_cents,
                    description = row.description,
                    kind = IncomeKind.valueOf(row.kind),
                    createdAt = Instant.parse(row.created_at),
                )
            }
        }

    override suspend fun monthlyTotal(yearMonth: YearMonth): Long =
        holder.withDatabase { db ->
            val (from, to) = monthBounds(yearMonth)
            db.financeQueries.sumIncomeEntriesByMonth(
                fromDate = from.toString(),
                toDate = to.toString(),
            ).executeAsOne()
        }
}
