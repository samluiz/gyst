package com.samluiz.gyst.presentation

import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.SubscriptionBillingMode
import com.samluiz.gyst.domain.model.YearMonth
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
    val endYearMonth: YearMonth? = null,
    val matchKeyword: String? = null,
    val billingMode: SubscriptionBillingMode = SubscriptionBillingMode.AUTO,
    val creditCardId: String? = null,
)

data class InstallmentDraft(
    val name: String,
    val amountCents: Long,
    val totalInstallments: Int,
    val categoryId: String,
    val creditCardId: String? = null,
)
