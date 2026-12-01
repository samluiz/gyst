package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.repository.CreditCardRepository

class SqlCreditCardRepository(private val holder: DatabaseHolder) : CreditCardRepository {
    override suspend fun upsert(card: CreditCard) {
        holder.withDatabase { db ->
            val activeFlag = if (card.active) 1L else 0L
            db.financeQueries.upsertCreditCard(
                name = card.name,
                closing_day = card.closingDay.toLong(),
                due_day = card.dueDay.toLong(),
                active = activeFlag,
                id = card.id,
                id_ = card.id,
                name_ = card.name,
                closing_day_ = card.closingDay.toLong(),
                due_day_ = card.dueDay.toLong(),
                active_ = activeFlag,
            )
        }
    }

    override suspend fun deactivate(id: String) {
        holder.withDatabase { db ->
            db.financeQueries.deactivateCreditCard(id)
        }
    }

    override suspend fun list(): List<CreditCard> =
        holder.withDatabase { db ->
            db.financeQueries.selectCreditCards().executeAsList().map { row ->
                CreditCard(
                    id = row.id,
                    name = row.name,
                    closingDay = row.closing_day.toInt(),
                    dueDay = row.due_day.toInt(),
                    active = row.active == 1L,
                )
            }
        }

    override suspend fun listActive(): List<CreditCard> =
        holder.withDatabase { db ->
            db.financeQueries.selectActiveCreditCards().executeAsList().map { row ->
                CreditCard(
                    id = row.id,
                    name = row.name,
                    closingDay = row.closing_day.toInt(),
                    dueDay = row.due_day.toInt(),
                    active = row.active == 1L,
                )
            }
        }
}
