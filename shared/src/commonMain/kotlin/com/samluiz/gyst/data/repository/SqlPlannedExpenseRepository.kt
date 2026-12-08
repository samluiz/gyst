package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.repository.PlannedExpenseRepository
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

class SqlPlannedExpenseRepository(private val holder: DatabaseHolder) : PlannedExpenseRepository {
    override suspend fun upsert(item: PlannedExpense) {
        holder.withDatabase { db ->
            val activeLong = if (item.active) 1L else 0L
            val partialLong = if (item.isCardBillPartial) 1L else 0L
            db.financeQueries.upsertPlannedExpense(
                name = item.name,
                amount_cents = item.amountCents,
                due_date = item.dueDate.toString(),
                category_id = item.categoryId,
                credit_card_id = item.creditCardId,
                is_card_bill_partial = partialLong,
                note = item.note,
                active = activeLong,
                id = item.id,
                id_ = item.id,
                name_ = item.name,
                amount_cents_ = item.amountCents,
                due_date_ = item.dueDate.toString(),
                category_id_ = item.categoryId,
                credit_card_id_ = item.creditCardId,
                is_card_bill_partial_ = partialLong,
                note_ = item.note,
                active_ = activeLong,
                created_at = item.createdAt.toString(),
            )
        }
    }

    override suspend fun delete(id: String) {
        holder.withDatabase { db ->
            db.financeQueries.deletePlannedExpense(id)
        }
    }

    override suspend fun findById(id: String): PlannedExpense? =
        holder.withDatabase { db ->
            db.financeQueries.selectPlannedExpenseById(id).executeAsOneOrNull()?.let {
                PlannedExpense(
                    id = it.id,
                    name = it.name,
                    amountCents = it.amount_cents,
                    dueDate = LocalDate.parse(it.due_date),
                    categoryId = it.category_id,
                    note = it.note,
                    active = it.active == 1L,
                    createdAt = Instant.parse(it.created_at),
                    creditCardId = it.credit_card_id,
                    isCardBillPartial = it.is_card_bill_partial == 1L,
                )
            }
        }

    override suspend fun list(): List<PlannedExpense> =
        holder.withDatabase { db ->
            db.financeQueries.selectAllPlannedExpenses().executeAsList().map {
                PlannedExpense(
                    id = it.id,
                    name = it.name,
                    amountCents = it.amount_cents,
                    dueDate = LocalDate.parse(it.due_date),
                    categoryId = it.category_id,
                    note = it.note,
                    active = it.active == 1L,
                    createdAt = Instant.parse(it.created_at),
                    creditCardId = it.credit_card_id,
                    isCardBillPartial = it.is_card_bill_partial == 1L,
                )
            }
        }

    override suspend fun listActive(): List<PlannedExpense> =
        holder.withDatabase { db ->
            db.financeQueries.selectActivePlannedExpenses().executeAsList().map {
                PlannedExpense(
                    id = it.id,
                    name = it.name,
                    amountCents = it.amount_cents,
                    dueDate = LocalDate.parse(it.due_date),
                    categoryId = it.category_id,
                    note = it.note,
                    active = it.active == 1L,
                    createdAt = Instant.parse(it.created_at),
                    creditCardId = it.credit_card_id,
                    isCardBillPartial = it.is_card_bill_partial == 1L,
                )
            }
        }
}
