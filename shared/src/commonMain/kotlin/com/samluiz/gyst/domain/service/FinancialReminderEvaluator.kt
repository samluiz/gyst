package com.samluiz.gyst.domain.service

import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.PaymentScheduleItem
import com.samluiz.gyst.domain.model.PlannedExpense
import com.samluiz.gyst.domain.model.PlannedIncome
import com.samluiz.gyst.domain.model.ScheduleKind
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.domain.model.Subscription
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.OpenFinanceTransactionMapper
import com.samluiz.gyst.domain.usecase.FinancialAnalytics
import com.samluiz.gyst.domain.usecase.OpenCardBillSummary
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlin.math.abs

data class FinancialReminderEvaluationInput(
    val today: LocalDate,
    val currentHour: Int,
    val activeCycleMonth: YearMonth,
    val cycleStart: LocalDate,
    val cycleEnd: LocalDate,
    val cycleConfig: FinancialCycleConfig? = null,
    val preferences: NotificationPreferences,
    val alreadySentKeys: Set<String>,
    val languageCode: String = "pt",
    val summary: MonthlySummary? = null,
    val previousCycleSummary: MonthlySummary? = null,
    val discretionarySpendCents: Long = 0L,
    val variableBudgetTargetCents: Long? = null,
    val weeklySpendCents: Long = 0L,
    val openCardBills: List<OpenCardBillSummary> = emptyList(),
    val dueSchedules: List<PaymentScheduleItem> = emptyList(),
    val subscriptionsById: Map<String, Subscription> = emptyMap(),
    val plannedExpensesById: Map<String, PlannedExpense> = emptyMap(),
    val plannedIncomes: List<PlannedIncome> = emptyList(),
    val freedThisCycleCents: Long = 0L,
    val endedInstallmentsCount: Int = 0,
    val subscriptions: List<Subscription> = emptyList(),
    val recentExpenses: List<Expense> = emptyList(),
)

object FinancialReminderEvaluator {
    private const val QUIET_START_HOUR = 22
    private const val QUIET_END_HOUR = 8
    private const val WARNING_CAP_PERCENT = 80

    fun evaluate(input: FinancialReminderEvaluationInput): List<FinancialNotificationCandidate> {
        val prefs = input.preferences
        if (!prefs.anyReminderEnabled) return emptyList()
        if (prefs.quietHoursEnabled && (input.currentHour >= QUIET_START_HOUR || input.currentHour < QUIET_END_HOUR)) {
            return emptyList()
        }

        val isPt = input.languageCode.lowercase().startsWith("pt")
        val canSendScheduled = input.currentHour >= prefs.preferredHour
        val candidates = mutableListOf<FinancialNotificationCandidate>()

        if (prefs.dueRemindersEnabled && canSendScheduled) {
            candidates += evaluateDueReminders(input, isPt)
        }
        if (prefs.paceAlertsEnabled) {
            candidates += evaluatePaceAndCap(input, isPt)
        }
        if (prefs.weeklyDigestEnabled && canSendScheduled && input.today.dayOfWeek == DayOfWeek.MONDAY) {
            evaluateWeeklyDigest(input, isPt)?.let(candidates::add)
        }
        if (prefs.cycleTurnoverEnabled && canSendScheduled && input.today == input.cycleStart) {
            evaluateCycleTurnover(input, isPt)?.let(candidates::add)
        }
        if (prefs.plannedIncomeRemindersEnabled && canSendScheduled) {
            candidates += evaluatePlannedIncomes(input, isPt)
        }
        if (prefs.paceAlertsEnabled && input.recentExpenses.isNotEmpty()) {
            val allSubs = input.subscriptions.ifEmpty { input.subscriptionsById.values.toList() }
            if (allSubs.isNotEmpty()) {
                candidates += evaluatePriceHikes(allSubs, input.recentExpenses, isPt)
            }
            candidates += evaluateDuplicateCharges(input.recentExpenses, isPt)
        }

        return candidates.filterNot { it.dedupKey in input.alreadySentKeys }
    }

    fun evaluatePriceHikes(
        subscriptions: List<Subscription>,
        expenses: List<Expense>,
        isPt: Boolean = true,
    ): List<FinancialNotificationCandidate> =
        FinancialAnalytics.detectSubscriptionPriceHikes(subscriptions, expenses).map { alert ->
            val prev = formatBrlSimple(alert.previousCents)
            val curr = formatBrlSimple(alert.currentCents)
            val delta = formatBrlSimple(alert.deltaCents)
            FinancialNotificationCandidate(
                dedupKey = "hike:${alert.subscriptionId}:${alert.expenseDate}:${alert.currentCents}",
                category = FinancialNotificationCategory.SUBSCRIPTION_PRICE_HIKE,
                title = if (isPt) "Possível reajuste: ${alert.subscriptionName}" else "Price hike: ${alert.subscriptionName}",
                body =
                    if (isPt) {
                        "Subiu de $prev para $curr (+$delta / +${alert.deltaPercent}%)."
                    } else {
                        "Increased from $prev to $curr (+$delta / +${alert.deltaPercent}%)."
                    },
                targetTab = "PLANNING",
            )
        }

    fun evaluateDuplicateCharges(
        expenses: List<Expense>,
        isPt: Boolean = true,
    ): List<FinancialNotificationCandidate> =
        FinancialAnalytics.detectDuplicateCharges(expenses).map { alert ->
            val amount = formatBrlSimple(alert.amountCents)
            FinancialNotificationCandidate(
                dedupKey = "dup:${alert.expenseIdA}:${alert.expenseIdB}",
                category = FinancialNotificationCategory.DUPLICATE_CHARGE,
                title = if (isPt) "Possível cobrança duplicada" else "Possible duplicate charge",
                body =
                    if (isPt) {
                        "${alert.description} ($amount) apareceu 2x em ${alert.daysApart} dia(s)."
                    } else {
                        "${alert.description} ($amount) appeared twice within ${alert.daysApart} day(s)."
                    },
                targetTab = "EXPENSES",
            )
        }

    private fun evaluateDueReminders(
        input: FinancialReminderEvaluationInput,
        isPt: Boolean,
    ): List<FinancialNotificationCandidate> {
        val results = mutableListOf<FinancialNotificationCandidate>()
        val targetDays = setOf(0, 2)

        input.openCardBills
            .filter { !it.isPaid && !it.isProjected && it.displayAmountCents > 0L && it.dueDate != null }
            .forEach { bill ->
                val dueDate = bill.dueDate ?: return@forEach
                val days = input.today.daysUntil(dueDate)
                if (days in targetDays) {
                    val tag = if (days == 0) "d0" else "d2"
                    val amount = formatBrlSimple(bill.displayAmountCents)
                    val title =
                        if (days == 0) {
                            if (isPt) "Fatura vence hoje" else "Card bill due today"
                        } else {
                            if (isPt) "Fatura vence em 2 dias" else "Card bill due in 2 days"
                        }
                    val body =
                        if (isPt) {
                            "${bill.cardName} ($amount) vence em ${formatDayMonth(dueDate)}."
                        } else {
                            "${bill.cardName} ($amount) is due on ${formatDayMonth(dueDate)}."
                        }
                    results +=
                        FinancialNotificationCandidate(
                            dedupKey = "due:card:${bill.cardId}:$dueDate:$tag",
                            category = FinancialNotificationCategory.DUE_REMINDER,
                            title = title,
                            body = body,
                            targetTab = "EXPENSES",
                        )
                }
            }

        input.dueSchedules
            .filter { it.status == ScheduleStatus.DUE }
            .forEach { item ->
                val days = input.today.daysUntil(item.dueDate)
                if (days !in targetDays) return@forEach
                val label = actionableScheduleLabel(item, input) ?: return@forEach

                val tag = if (days == 0) "d0" else "d2"
                val amount = formatBrlSimple(item.amountCents)
                val title =
                    if (days == 0) {
                        if (isPt) "Conta vence hoje" else "Bill due today"
                    } else {
                        if (isPt) "Conta vence em 2 dias" else "Bill due in 2 days"
                    }
                val body =
                    if (isPt) {
                        "$label ($amount) vence em ${formatDayMonth(item.dueDate)}."
                    } else {
                        "$label ($amount) is due on ${formatDayMonth(item.dueDate)}."
                    }
                results +=
                    FinancialNotificationCandidate(
                        dedupKey = "due:sched:${item.id}:$tag",
                        category = FinancialNotificationCategory.DUE_REMINDER,
                        title = title,
                        body = body,
                        targetTab = "EXPENSES",
                    )
            }

        return results.take(3)
    }

    private fun evaluatePaceAndCap(
        input: FinancialReminderEvaluationInput,
        isPt: Boolean,
    ): List<FinancialNotificationCandidate> {
        val summary = input.summary ?: return emptyList()
        val remainingDays = (input.today.daysUntil(input.cycleEnd) + 1).coerceAtLeast(1)
        val cap = input.variableBudgetTargetCents?.takeIf { it > 0L }

        if (cap != null && input.discretionarySpendCents > 0L) {
            val pct = ((input.discretionarySpendCents * 100L) / cap).toInt()
            if (pct >= 100) {
                val over = formatBrlSimple(input.discretionarySpendCents - cap)
                return listOf(
                    FinancialNotificationCandidate(
                        dedupKey = "cap:${input.activeCycleMonth}:100",
                        category = FinancialNotificationCategory.PACE_AND_CAP,
                        title = if (isPt) "Teto variável atingido" else "Variable cap reached",
                        body =
                            if (isPt) {
                                "Seus gastos variáveis passaram o teto em $over. Restam $remainingDays dias no ciclo."
                            } else {
                                "Variable spending exceeded your cap by $over with $remainingDays days left in the cycle."
                            },
                        targetTab = "SUMMARY",
                    ),
                )
            }
            if (pct >= WARNING_CAP_PERCENT) {
                val left = (cap - input.discretionarySpendCents).coerceAtLeast(0L)
                val perDay = left / remainingDays.toLong()
                return listOf(
                    FinancialNotificationCandidate(
                        dedupKey = "cap:${input.activeCycleMonth}:80",
                        category = FinancialNotificationCategory.PACE_AND_CAP,
                        title = if (isPt) "$pct% do teto variável usado" else "$pct% of variable cap used",
                        body =
                            if (isPt) {
                                "Restam ${formatBrlSimple(left)} para os próximos $remainingDays dias (${formatBrlSimple(perDay)}/dia)."
                            } else {
                                "${formatBrlSimple(left)} left for the next $remainingDays days (${formatBrlSimple(perDay)}/day)."
                            },
                        targetTab = "SUMMARY",
                    ),
                )
            }
        }
        if (summary.totalIncomeCents > 0L && summary.remainingTotalCents < 0L) {
            val deficit = formatBrlSimple(abs(summary.remainingTotalCents))
            return listOf(
                FinancialNotificationCandidate(
                    dedupKey = "cap:${input.activeCycleMonth}:negative",
                    category = FinancialNotificationCategory.PACE_AND_CAP,
                    title = if (isPt) "Saldo do ciclo ficou negativo" else "Cycle balance went negative",
                    body =
                        if (isPt) {
                            "O ciclo atual está em -$deficit com $remainingDays dias restantes. Revise seus gastos no Gyst."
                        } else {
                            "Your current cycle is at -$deficit with $remainingDays days left. Review your spending in Gyst."
                        },
                    targetTab = "SUMMARY",
                ),
            )
        }

        return emptyList()
    }

    private fun evaluateWeeklyDigest(
        input: FinancialReminderEvaluationInput,
        isPt: Boolean,
    ): FinancialNotificationCandidate? {
        val summary = input.summary ?: return null
        val horizon = input.today.plus(DatePeriod(days = 7))
        val dueNext7Days =
            input.openCardBills.count { !it.isPaid && !it.isProjected && it.dueDate != null && it.dueDate in input.today..horizon } +
                input.dueSchedules.count {
                    it.status == ScheduleStatus.DUE &&
                        it.dueDate in input.today..horizon &&
                        actionableScheduleLabel(it, input) != null
                }
        val spentText = formatBrlSimple(input.weeklySpendCents)
        val freeText = formatBrlSimple(summary.remainingTotalCents)
        val body =
            if (isPt) {
                val duePart = if (dueNext7Days > 0) " • $dueNext7Days a vencer em 7 dias" else ""
                "Últimos 7 dias: $spentText • Livre no ciclo: $freeText$duePart."
            } else {
                val duePart = if (dueNext7Days > 0) " • $dueNext7Days due in 7 days" else ""
                "Last 7 days: $spentText • Cycle free balance: $freeText$duePart."
            }
        return FinancialNotificationCandidate(
            dedupKey = "weekly:${input.today}",
            category = FinancialNotificationCategory.WEEKLY_DIGEST,
            title = if (isPt) "Resumo da semana" else "Weekly finance digest",
            body = body,
            targetTab = "SUMMARY",
        )
    }

    private fun evaluateCycleTurnover(
        input: FinancialReminderEvaluationInput,
        isPt: Boolean,
    ): FinancialNotificationCandidate? {
        val prev = input.previousCycleSummary
        val prevResultPart =
            if (prev != null && prev.totalIncomeCents > 0L) {
                if (prev.remainingTotalCents >= 0L) {
                    if (isPt) {
                        "O ciclo anterior fechou com ${formatBrlSimple(prev.remainingTotalCents)} livre."
                    } else {
                        "Last cycle closed with ${formatBrlSimple(prev.remainingTotalCents)} free."
                    }
                } else {
                    if (isPt) {
                        "O ciclo anterior fechou em -${formatBrlSimple(abs(prev.remainingTotalCents))}."
                    } else {
                        "Last cycle closed at -${formatBrlSimple(abs(prev.remainingTotalCents))}."
                    }
                }
            } else {
                ""
            }
        val freedPart =
            if (input.freedThisCycleCents > 0L && input.endedInstallmentsCount > 0) {
                if (isPt) {
                    " ${input.endedInstallmentsCount} parcela(s) terminaram e liberaram ${formatBrlSimple(input.freedThisCycleCents)}/mês."
                } else {
                    " ${input.endedInstallmentsCount} installment(s) ended, freeing ${formatBrlSimple(input.freedThisCycleCents)}/mo."
                }
            } else {
                ""
            }
        val body =
            (prevResultPart + freedPart).trim().ifBlank {
                if (isPt) {
                    "Seu novo ciclo financeiro começou hoje. Confira o saldo previsto no Gyst."
                } else {
                    "Your new financial cycle started today. Check your projected balance in Gyst."
                }
            }
        return FinancialNotificationCandidate(
            dedupKey = "turnover:${input.activeCycleMonth}",
            category = FinancialNotificationCategory.CYCLE_TURNOVER,
            title = if (isPt) "Novo ciclo começou" else "New financial cycle started",
            body = body,
            targetTab = "PLANNING",
        )
    }

    private fun actionableScheduleLabel(
        item: PaymentScheduleItem,
        input: FinancialReminderEvaluationInput,
    ): String? =
        when (item.kind) {
            ScheduleKind.SUBSCRIPTION -> {
                val sub = input.subscriptionsById[item.refId]
                if (sub != null && !sub.creditCardId.isNullOrBlank()) null else sub?.name
            }
            ScheduleKind.PLANNED -> {
                val planned = input.plannedExpensesById[item.refId]
                if (planned != null && !planned.creditCardId.isNullOrBlank()) null else planned?.name
            }
            ScheduleKind.INSTALLMENT -> null
        }

    private fun evaluatePlannedIncomes(
        input: FinancialReminderEvaluationInput,
        isPt: Boolean,
    ): List<FinancialNotificationCandidate> {
        val ym = input.activeCycleMonth
        return input.plannedIncomes
            .filter { item ->
                if (!item.appliesToMonth(ym) || item.isReceivedForMonth(ym)) return@filter false
                val expectedDate =
                    if (input.cycleConfig != null) {
                        FinancialAnalytics.resolveExpectedDateInCycle(ym, input.cycleConfig, item.expectedDay)
                    } else {
                        val expectedDay = item.expectedDay.coerceIn(1, 31)
                        val candidates =
                            listOf(
                                OpenFinanceTransactionMapper.dateForMonthDay(ym, expectedDay),
                                OpenFinanceTransactionMapper.dateForMonthDay(ym.plusMonths(-1), expectedDay),
                                OpenFinanceTransactionMapper.dateForMonthDay(ym.plusMonths(1), expectedDay),
                            )
                        candidates.firstOrNull { it >= input.cycleStart && it <= input.cycleEnd } ?: candidates.first()
                    }
                expectedDate == input.today
            }
            .map { item ->
                val amount = formatBrlSimple(item.amountForMonth(ym))
                FinancialNotificationCandidate(
                    dedupKey = "income:${item.id}:$ym",
                    category = FinancialNotificationCategory.PLANNED_INCOME,
                    title = if (isPt) "Receita prevista para hoje" else "Planned income expected today",
                    body =
                        if (isPt) {
                            "${item.name} ($amount) está prevista para hoje. Confira ou marque como recebida."
                        } else {
                            "${item.name} ($amount) is expected today. Check your account or mark it received."
                        },
                    targetTab = "EXPENSES",
                )
            }
    }

    private fun formatDayMonth(date: LocalDate): String {
        val d = date.dayOfMonth.toString().padStart(2, '0')
        val m = date.monthNumber.toString().padStart(2, '0')
        return "$d/$m"
    }

    private fun formatBrlSimple(cents: Long): String {
        val sign = if (cents < 0L) "-" else ""
        val absVal = abs(cents)
        val whole = absVal / 100L
        val frac = (absVal % 100L).toString().padStart(2, '0')
        val wholeFormatted = whole.toString().reversed().chunked(3).joinToString(".").reversed()
        return "${sign}R$ $wholeFormatted,$frac"
    }
}
