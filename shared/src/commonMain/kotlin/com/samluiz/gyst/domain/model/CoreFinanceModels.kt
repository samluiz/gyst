package com.samluiz.gyst.domain.model

import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/**
 * Persistent user-defined rule that overrides Open Finance / automatic merchant categorization
 * and display labeling before [com.samluiz.gyst.domain.openfinance.BrazilianMerchantBrain] runs.
 */
data class MerchantRule(
    val id: String,
    val keyword: String,
    val categoryId: String,
    val customLabel: String? = null,
    val ignoreTransaction: Boolean = false,
    val ownerLabel: String? = null,
    val active: Boolean = true,
    val createdAt: Instant,
)

/**
 * Point-in-time snapshot of net worth and reserve evolution for a financial cycle month.
 * All monetary amounts are strictly in [Long] cents.
 */
data class NetWorthSnapshot(
    val yearMonth: YearMonth,
    val totalReservesCents: Long,
    val totalBankBalanceCents: Long,
    val remainingInstallmentsCents: Long,
    val netWorthCents: Long,
    val capturedAt: Instant,
)

/**
 * Alert raised when a matched recurring subscription charge increases by at least 5% AND R$ 5,00
 * above the subscription's configured amount.
 */
data class SubscriptionPriceHikeAlert(
    val subscriptionId: String,
    val subscriptionName: String,
    val previousCents: Long,
    val currentCents: Long,
    val deltaCents: Long,
    val deltaPercent: Int,
    val expenseDate: LocalDate,
)

/**
 * Alert raised when two non-installment expenses share the same normalized merchant/description
 * and exact positive amount within 48 hours (`<= 2` days).
 */
data class DuplicateChargeAlert(
    val expenseIdA: String,
    val expenseIdB: String,
    val description: String,
    val amountCents: Long,
    val dateA: LocalDate,
    val dateB: LocalDate,
    val daysApart: Int,
)

/**
 * Comparison between prepaying remaining installments with a discount vs keeping that cash
 * invested in net CDI while drawing down each installment monthly. All money in [Long] cents.
 */
data class InstallmentPrepaymentComparison(
    val nominalRemainingCents: Long,
    val prepaymentCostCents: Long,
    val discountSavedCents: Long,
    val cdiYieldIfInvestedCents: Long,
    val netAdvantagePrepayCents: Long,
    val recommendPrepay: Boolean,
)
