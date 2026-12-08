package com.samluiz.gyst.data.repository

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.repository.*
import com.samluiz.gyst.domain.usecase.id
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

class SqlCommitmentPaymentRepository(private val holder: DatabaseHolder) : CommitmentPaymentRepository {
    override suspend fun markSchedulePaidAndCreateExpense(
        scheduleItemId: String,
        categoryId: String,
        paymentMethod: PaymentMethod,
        note: String?,
    ) {
        holder.withDatabase { db ->
            val q = db.financeQueries
            db.transaction {
                val item = q.selectScheduleItemById(scheduleItemId).executeAsOneOrNull() ?: return@transaction
                val now = Clock.System.now()
                val paidAt = now.toString()
                val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
                val dueDate = runCatching { LocalDate.parse(item.due_date) }.getOrDefault(today)
                val occurredDate = if (dueDate > today) today else dueDate
                val commitmentName =
                    when (runCatching { ScheduleKind.valueOf(item.kind) }.getOrNull()) {
                        ScheduleKind.SUBSCRIPTION -> q.selectSubscriptionById(item.ref_id).executeAsOneOrNull()?.name
                        ScheduleKind.INSTALLMENT -> q.selectInstallmentPlanById(item.ref_id).executeAsOneOrNull()?.name
                        ScheduleKind.PLANNED -> q.selectPlannedExpenseById(item.ref_id).executeAsOneOrNull()?.name
                        null -> null
                    }
                val resolvedTitle =
                    note?.takeIf { it.isNotBlank() && it != "Pagamento agendado" }
                        ?: commitmentName?.takeIf(String::isNotBlank)
                        ?: note
                        ?: "Pagamento agendado"
                val expenseId = id("exp-sch")
                q.updateScheduleStatus(ScheduleStatus.PAID.name, paidAt, scheduleItemId)
                q.upsertExpense(
                    occurred_at = occurredDate.toString(),
                    amount_cents = item.amount_cents,
                    category_id = categoryId,
                    note = resolvedTitle,
                    merchant = commitmentName?.takeIf(String::isNotBlank) ?: resolvedTitle,
                    payment_method = paymentMethod.name,
                    recurrence_type = RecurrenceType.ONE_TIME.name,
                    created_at = paidAt,
                    schedule_item_id = scheduleItemId,
                    recurrence_series_id = null,
                    credit_card_id = null,
                    id = expenseId,
                    id_ = expenseId,
                    occurred_at_ = occurredDate.toString(),
                    amount_cents_ = item.amount_cents,
                    category_id_ = categoryId,
                    note_ = resolvedTitle,
                    merchant_ = commitmentName?.takeIf(String::isNotBlank) ?: resolvedTitle,
                    payment_method_ = paymentMethod.name,
                    recurrence_type_ = RecurrenceType.ONE_TIME.name,
                    created_at_ = paidAt,
                    schedule_item_id_ = scheduleItemId,
                    recurrence_series_id_ = null,
                    credit_card_id_ = null,
                )
            }
        }
    }
}
