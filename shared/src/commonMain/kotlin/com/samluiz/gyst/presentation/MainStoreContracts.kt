package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.PaymentMethod
import kotlinx.datetime.LocalDate

data class ExpenseDraft(
    val amountCents: Long,
    val categoryId: String,
    val note: String?,
    val recurringMonthly: Boolean,
    val occurredAt: LocalDate? = null,
    val paymentMethod: PaymentMethod = PaymentMethod.DEBIT,
    val creditCardId: String? = null,
)

data class SubscriptionDraft(
    val name: String,
    val amountCents: Long,
    val billingDay: Int,
    val categoryId: String,
)

data class InstallmentDraft(
    val name: String,
    val amountCents: Long,
    val totalInstallments: Int,
    val categoryId: String,
)
