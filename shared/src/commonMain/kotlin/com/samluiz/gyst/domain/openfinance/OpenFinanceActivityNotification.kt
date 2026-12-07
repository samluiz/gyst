package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.PaymentMethod
import kotlinx.datetime.LocalDate

enum class OpenFinanceActivityEventKind {
    EXPENSE,
    TRANSFER_OUT,
    INCOME,
    REFUND,
    INTERNAL_TRANSFER,
    BALANCE_INCREASE,
}

/**
 * Pure domain notification payload emitted by [OpenFinanceSyncService] when an incremental sync
 * detects a new transaction, transfer, income, refund, or meaningful bank balance increase.
 * Monetary values remain strictly in [Long] cents.
 */
data class OpenFinanceActivityEvent(
    val id: String,
    val kind: OpenFinanceActivityEventKind,
    val title: String,
    val institutionName: String,
    val amountCents: Long,
    val paymentMethod: PaymentMethod? = null,
    val occurredAt: LocalDate? = null,
    val newBalanceCents: Long? = null,
    val targetKind: OpenFinanceEntityKind? = null,
    val targetId: String? = null,
)

/**
 * Platform sink responsible for presenting user-facing notifications when Open Finance detects
 * new financial activity in the foreground or background.
 */
interface OpenFinanceActivityNotifier {
    suspend fun notifyEvents(events: List<OpenFinanceActivityEvent>)
}

object NoOpOpenFinanceActivityNotifier : OpenFinanceActivityNotifier {
    override suspend fun notifyEvents(events: List<OpenFinanceActivityEvent>) = Unit
}
