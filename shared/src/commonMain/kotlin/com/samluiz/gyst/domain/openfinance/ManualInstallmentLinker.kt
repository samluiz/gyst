package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.normalizeTransactionText
import kotlin.math.abs

/**
 * A card installment purchase as reported by the bank, either from a synced charge
 * ([trackedPlanId] is null) or from an [InstallmentPlan] already auto-tracked for it.
 */
data class BankInstallmentPurchase(
    val creditCardId: String,
    val totalInstallments: Int,
    val monthlyAmountCents: Long,
    val startYearMonth: YearMonth,
    val metadata: OpenFinanceEntityMetadata,
    val trackedPlanId: String? = null,
)

data class ManualInstallmentLink(
    val manualPlan: InstallmentPlan,
    val purchase: BankInstallmentPurchase,
)

/**
 * Pairs installment plans typed in by the user (no Open Finance metadata) with the bank purchase
 * they describe. Friendly names such as "Passagens RJ" share no text with the bank's merchant, so
 * identity comes from card, installment count, first cycle and amount. Only unambiguous one-to-one
 * pairs are returned; a shared name token decides between otherwise equal options.
 */
object ManualInstallmentLinker {
    fun link(
        manualPlans: List<InstallmentPlan>,
        purchases: List<BankInstallmentPurchase>,
    ): List<ManualInstallmentLink> {
        val pairs =
            manualPlans.flatMap { plan ->
                purchases
                    .filter { describesSamePurchase(plan, it) }
                    .map { ManualInstallmentLink(plan, it) }
            }
        val named = uniquePairs(pairs.filter { sharesNameToken(it.manualPlan, it.purchase) })
        val linkedPlanIds = named.mapTo(mutableSetOf()) { it.manualPlan.id }
        val remaining =
            pairs.filter { pair ->
                pair.manualPlan.id !in linkedPlanIds && named.none { it.purchase == pair.purchase }
            }
        return named + uniquePairs(remaining)
    }

    private fun uniquePairs(pairs: List<ManualInstallmentLink>): List<ManualInstallmentLink> =
        pairs.filter { pair ->
            pairs.count { it.manualPlan.id == pair.manualPlan.id } == 1 &&
                pairs.count { it.purchase == pair.purchase } == 1
        }

    private fun describesSamePurchase(
        plan: InstallmentPlan,
        purchase: BankInstallmentPurchase,
    ): Boolean =
        plan.active &&
            plan.creditCardId == purchase.creditCardId &&
            plan.totalInstallments == purchase.totalInstallments &&
            plan.startYearMonth == purchase.startYearMonth &&
            // Splitting a total into N installments shifts at most N cents between them.
            abs(plan.monthlyAmountCents - purchase.monthlyAmountCents) <= plan.totalInstallments

    private fun sharesNameToken(
        plan: InstallmentPlan,
        purchase: BankInstallmentPurchase,
    ): Boolean {
        val bankTokens =
            nameTokens("${purchase.metadata.descriptionRaw.orEmpty()} ${purchase.metadata.merchantName.orEmpty()}")
        return nameTokens(plan.name).any { it in bankTokens }
    }

    private fun nameTokens(raw: String): Set<String> =
        normalizeTransactionText(raw)
            .split(Regex("[^a-z0-9]+"))
            .filterTo(mutableSetOf()) { it.length >= 4 }
}
