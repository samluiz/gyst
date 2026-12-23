package com.samluiz.gyst.domain.service

import com.samluiz.gyst.domain.model.YearMonth
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToLong

sealed interface AdvisorActionProposal {
    val key: String

    data class AddPlannedIncome(
        override val key: String,
        val name: String,
        val amountCents: Long,
        val recurringMonthly: Boolean,
        val expectedDay: Int,
        val startYearMonth: YearMonth,
        val endYearMonth: YearMonth? = null,
        val note: String? = null,
    ) : AdvisorActionProposal

    data class AddPlannedExpense(
        override val key: String,
        val name: String,
        val amountCents: Long,
        val dueDate: LocalDate,
        val categoryName: String? = null,
        val note: String? = null,
    ) : AdvisorActionProposal

    data class CreateSavingsGoal(
        override val key: String,
        val name: String,
        val targetCents: Long,
        val targetMonth: YearMonth? = null,
        val monthlyAllocationPercentBps: Int = 0,
    ) : AdvisorActionProposal

    data class AddInstallment(
        override val key: String,
        val name: String,
        val totalAmountCents: Long,
        val totalInstallments: Int,
        val categoryName: String? = null,
    ) : AdvisorActionProposal

    data class SetVariableBudgetCap(
        override val key: String,
        val monthlyCapCents: Long,
    ) : AdvisorActionProposal

    data class MoveIncomeToCycle(
        override val key: String,
        val incomeDescription: String,
        val targetMonth: YearMonth,
    ) : AdvisorActionProposal

    data class RecategorizeMerchant(
        override val key: String,
        val merchantKeyword: String,
        val categoryName: String,
        val saveRule: Boolean = true,
    ) : AdvisorActionProposal

    data class MarkBillPaid(
        override val key: String,
        val cardName: String,
        val amountCents: Long? = null,
    ) : AdvisorActionProposal

    data class UpdateSubscriptionAmount(
        override val key: String,
        val subscriptionName: String,
        val newAmountCents: Long,
    ) : AdvisorActionProposal
}

data class ParsedAdvisorMessage(
    val markdownContent: String,
    val actions: List<AdvisorActionProposal>,
    val hasPendingActionBlock: Boolean = false,
)

private val actionFenceRegex = Regex("""```gyst-action\s+([\s\S]*?)```""", RegexOption.IGNORE_CASE)
private val openActionFenceRegex = Regex("""```gyst-action[\s\S]*$""", RegexOption.IGNORE_CASE)
private val actionJson = Json { ignoreUnknownKeys = true }

fun parseAdvisorMessage(
    rawContent: String,
    fallbackMonth: YearMonth,
): ParsedAdvisorMessage {
    if (!rawContent.contains("```gyst-action", ignoreCase = true)) {
        return ParsedAdvisorMessage(markdownContent = rawContent, actions = emptyList())
    }
    val actions = mutableListOf<AdvisorActionProposal>()
    var idx = 0
    val withoutCompleted =
        actionFenceRegex.replace(rawContent) { match ->
            val jsonText = match.groupValues[1].trim()
            parseSingleAction(jsonText, fallbackMonth, idx++)?.let { actions.add(it) }
            ""
        }
    val hasPending = openActionFenceRegex.containsMatchIn(withoutCompleted)
    val cleanedMarkdown =
        if (hasPending) {
            openActionFenceRegex.replace(withoutCompleted, "")
        } else {
            withoutCompleted
        }.trim()
    return ParsedAdvisorMessage(
        markdownContent = cleanedMarkdown,
        actions = actions,
        hasPendingActionBlock = hasPending,
    )
}

fun deriveAutoConversationTitle(prompt: String): String {
    val singleLine =
        prompt
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trimStart('?', '!', '-', '•', '"', '\'')
    if (singleLine.length <= 42) return singleLine
    val cut = singleLine.take(42)
    val lastSpace = cut.lastIndexOf(' ')
    val clipped = if (lastSpace >= 20) cut.substring(0, lastSpace) else cut
    return clipped.trimEnd(',', ';', ':', '-') + "…"
}

private fun parseSingleAction(
    jsonText: String,
    fallbackMonth: YearMonth,
    index: Int,
): AdvisorActionProposal? {
    val obj = runCatching { actionJson.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return null
    val type = obj.str("type")?.lowercase() ?: return null
    val key = "act-$index-$type-${jsonText.hashCode()}"
    return when (type) {
        "add_planned_income" -> {
            val name = obj.str("name")?.takeIf(String::isNotBlank) ?: return null
            val amountCents = obj.moneyCents("amount_cents", "amount") ?: return null
            if (amountCents <= 0L) return null
            val recurring = obj.bool("recurring_monthly") ?: obj.bool("recurring") ?: false
            val expectedDay = (obj.int("expected_day") ?: obj.int("day") ?: 5).coerceIn(1, 31)
            val startYm = obj.str("start_month")?.let(::parseYearMonthOrNull) ?: fallbackMonth
            val endYm = obj.str("end_month")?.let(::parseYearMonthOrNull)?.takeIf { it >= startYm }
            AdvisorActionProposal.AddPlannedIncome(
                key = key,
                name = name.take(80),
                amountCents = amountCents,
                recurringMonthly = recurring,
                expectedDay = expectedDay,
                startYearMonth = startYm,
                endYearMonth = if (recurring) endYm else null,
                note = obj.str("note")?.takeIf(String::isNotBlank)?.take(120),
            )
        }
        "add_planned_expense" -> {
            val name = obj.str("name")?.takeIf(String::isNotBlank) ?: return null
            val amountCents = obj.moneyCents("amount_cents", "amount") ?: return null
            if (amountCents <= 0L) return null
            val dueDate =
                obj.str("due_date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?: LocalDate(fallbackMonth.year, fallbackMonth.month, (obj.int("day") ?: 10).coerceIn(1, 28))
            AdvisorActionProposal.AddPlannedExpense(
                key = key,
                name = name.take(80),
                amountCents = amountCents,
                dueDate = dueDate,
                categoryName = obj.str("category")?.takeIf(String::isNotBlank),
                note = obj.str("note")?.takeIf(String::isNotBlank)?.take(120),
            )
        }
        "create_savings_goal" -> {
            val name = obj.str("name")?.takeIf(String::isNotBlank) ?: return null
            val targetCents = obj.moneyCents("target_cents", "target_amount") ?: return null
            if (targetCents <= 0L) return null
            val targetMonth = obj.str("target_month")?.let(::parseYearMonthOrNull)
            val pctBps =
                obj.int("monthly_allocation_percent_bps")
                    ?: obj.double("monthly_allocation_percent")?.let { (it * 100.0).roundToLong().toInt() }
                    ?: 0
            AdvisorActionProposal.CreateSavingsGoal(
                key = key,
                name = name.take(80),
                targetCents = targetCents,
                targetMonth = targetMonth,
                monthlyAllocationPercentBps = pctBps.coerceIn(0, 10_000),
            )
        }
        "add_installment" -> {
            val name = obj.str("name")?.takeIf(String::isNotBlank) ?: return null
            val totalCents = obj.moneyCents("total_amount_cents", "total_amount") ?: return null
            val count = (obj.int("total_installments") ?: obj.int("installments") ?: 0).coerceIn(2, 120)
            if (totalCents <= 0L || count < 2) return null
            AdvisorActionProposal.AddInstallment(
                key = key,
                name = name.take(80),
                totalAmountCents = totalCents,
                totalInstallments = count,
                categoryName = obj.str("category")?.takeIf(String::isNotBlank),
            )
        }
        "set_variable_budget_cap" -> {
            val monthlyCapCents = obj.moneyCents("monthly_cap_cents", "monthly_cap") ?: return null
            if (monthlyCapCents <= 0L) return null
            AdvisorActionProposal.SetVariableBudgetCap(
                key = key,
                monthlyCapCents = monthlyCapCents,
            )
        }
        "move_income_to_cycle" -> {
            val description =
                (obj.str("income_description") ?: obj.str("description") ?: obj.str("name"))
                    ?.takeIf(String::isNotBlank)
                    ?: return null
            val targetMonth = obj.str("target_month")?.let(::parseYearMonthOrNull) ?: return null
            AdvisorActionProposal.MoveIncomeToCycle(
                key = key,
                incomeDescription = description.take(80),
                targetMonth = targetMonth,
            )
        }
        "recategorize_merchant" -> {
            val keyword =
                (obj.str("merchant_keyword") ?: obj.str("merchant"))
                    ?.takeIf(String::isNotBlank)
                    ?: return null
            val categoryName =
                (obj.str("category_name") ?: obj.str("category"))
                    ?.takeIf(String::isNotBlank)
                    ?: return null
            val saveRule = obj.bool("save_rule") ?: true
            AdvisorActionProposal.RecategorizeMerchant(
                key = key,
                merchantKeyword = keyword.take(80),
                categoryName = categoryName.take(60),
                saveRule = saveRule,
            )
        }
        "mark_bill_paid" -> {
            val cardName =
                (obj.str("card_name") ?: obj.str("card") ?: obj.str("name"))
                    ?.takeIf(String::isNotBlank)
                    ?: return null
            val amountCents = obj.moneyCents("amount_cents", "amount")
            if (amountCents != null && amountCents <= 0L) return null
            AdvisorActionProposal.MarkBillPaid(
                key = key,
                cardName = cardName.take(80),
                amountCents = amountCents,
            )
        }
        "update_subscription_amount" -> {
            val subscriptionName =
                (obj.str("subscription_name") ?: obj.str("name"))
                    ?.takeIf(String::isNotBlank)
                    ?: return null
            val newAmountCents =
                obj.moneyCents("new_amount_cents", "new_amount")
                    ?: obj.moneyCents("amount_cents", "amount")
                    ?: return null
            if (newAmountCents <= 0L) return null
            AdvisorActionProposal.UpdateSubscriptionAmount(
                key = key,
                subscriptionName = subscriptionName.take(80),
                newAmountCents = newAmountCents,
            )
        }
        else -> null
    }
}

private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull?.trim()

private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

private fun JsonObject.bool(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull

private fun JsonObject.double(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull

private fun JsonObject.moneyCents(
    centsKey: String,
    majorKey: String,
): Long? {
    this[centsKey]?.jsonPrimitive?.longOrNull?.let { return it }
    this[majorKey]?.jsonPrimitive?.doubleOrNull?.let { return (it * 100.0).roundToLong() }
    return null
}

private fun parseYearMonthOrNull(raw: String): YearMonth? {
    val parts = raw.trim().split('-')
    if (parts.size != 2) return null
    val y = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
    return YearMonth(y, m)
}
