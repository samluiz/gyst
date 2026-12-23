package com.samluiz.gyst.android.widget

import android.content.Context
import com.samluiz.gyst.android.openfinance.OpenFinanceActivityFormatter
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.ScheduleStatus
import com.samluiz.gyst.presentation.MainState
import com.samluiz.gyst.presentation.MainStore
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.core.Koin
import java.util.Locale
import kotlin.time.Clock

data class GystWidgetSnapshot(
    val hasData: Boolean = false,
    val dailySafeSpendCents: Long = 0L,
    val remainingCents: Long = 0L,
    val cycleLabel: String = "",
    val cycleProgressPercent: Int = 0,
    val elapsedDays: Int = 0,
    val totalDays: Int = 0,
    val nextDueTitle: String? = null,
    val nextDueAmountCents: Long? = null,
    val nextDueDateLabel: String? = null,
    val updatedAtEpochMillis: Long = 0L,
)

object GystWidgetSnapshotStore {
    private const val PREFS_NAME = "gyst_widget_snapshot"
    private const val KEY_HAS_DATA = "has_data"
    private const val KEY_DAILY_SAFE_SPEND_CENTS = "daily_safe_spend_cents"
    private const val KEY_REMAINING_CENTS = "remaining_cents"
    private const val KEY_CYCLE_LABEL = "cycle_label"
    private const val KEY_CYCLE_PROGRESS_PERCENT = "cycle_progress_percent"
    private const val KEY_ELAPSED_DAYS = "elapsed_days"
    private const val KEY_TOTAL_DAYS = "total_days"
    private const val KEY_NEXT_DUE_TITLE = "next_due_title"
    private const val KEY_NEXT_DUE_AMOUNT_CENTS = "next_due_amount_cents"
    private const val KEY_NEXT_DUE_DATE_LABEL = "next_due_date_label"
    private const val KEY_UPDATED_AT = "updated_at_epoch_millis"

    private val PT_MONTHS =
        arrayOf("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez")
    private val EN_MONTHS =
        arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    fun save(
        context: Context,
        snapshot: GystWidgetSnapshot,
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putBoolean(KEY_HAS_DATA, snapshot.hasData)
            putLong(KEY_DAILY_SAFE_SPEND_CENTS, snapshot.dailySafeSpendCents)
            putLong(KEY_REMAINING_CENTS, snapshot.remainingCents)
            putString(KEY_CYCLE_LABEL, snapshot.cycleLabel)
            putInt(KEY_CYCLE_PROGRESS_PERCENT, snapshot.cycleProgressPercent.coerceIn(0, 100))
            putInt(KEY_ELAPSED_DAYS, snapshot.elapsedDays)
            putInt(KEY_TOTAL_DAYS, snapshot.totalDays)
            if (snapshot.nextDueTitle != null) {
                putString(KEY_NEXT_DUE_TITLE, snapshot.nextDueTitle)
            } else {
                remove(KEY_NEXT_DUE_TITLE)
            }
            if (snapshot.nextDueAmountCents != null) {
                putLong(KEY_NEXT_DUE_AMOUNT_CENTS, snapshot.nextDueAmountCents)
            } else {
                remove(KEY_NEXT_DUE_AMOUNT_CENTS)
            }
            if (snapshot.nextDueDateLabel != null) {
                putString(KEY_NEXT_DUE_DATE_LABEL, snapshot.nextDueDateLabel)
            } else {
                remove(KEY_NEXT_DUE_DATE_LABEL)
            }
            putLong(KEY_UPDATED_AT, snapshot.updatedAtEpochMillis)
            apply()
        }
    }

    fun load(context: Context): GystWidgetSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasData = prefs.getBoolean(KEY_HAS_DATA, false)
        if (!hasData) return GystWidgetSnapshot(hasData = false)
        val nextDueAmount =
            if (prefs.contains(KEY_NEXT_DUE_AMOUNT_CENTS)) {
                prefs.getLong(KEY_NEXT_DUE_AMOUNT_CENTS, 0L)
            } else {
                null
            }
        return GystWidgetSnapshot(
            hasData = true,
            dailySafeSpendCents = prefs.getLong(KEY_DAILY_SAFE_SPEND_CENTS, 0L),
            remainingCents = prefs.getLong(KEY_REMAINING_CENTS, 0L),
            cycleLabel = prefs.getString(KEY_CYCLE_LABEL, "").orEmpty(),
            cycleProgressPercent = prefs.getInt(KEY_CYCLE_PROGRESS_PERCENT, 0).coerceIn(0, 100),
            elapsedDays = prefs.getInt(KEY_ELAPSED_DAYS, 0),
            totalDays = prefs.getInt(KEY_TOTAL_DAYS, 0),
            nextDueTitle = prefs.getString(KEY_NEXT_DUE_TITLE, null)?.takeIf(String::isNotBlank),
            nextDueAmountCents = nextDueAmount,
            nextDueDateLabel = prefs.getString(KEY_NEXT_DUE_DATE_LABEL, null)?.takeIf(String::isNotBlank),
            updatedAtEpochMillis = prefs.getLong(KEY_UPDATED_AT, 0L),
        )
    }

    fun updateFromState(
        context: Context,
        state: MainState,
        todayDate: LocalDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date,
        isPortuguese: Boolean = Locale.getDefault().language.lowercase().startsWith("pt"),
    ): GystWidgetSnapshot? {
        val snapshot = buildSnapshot(state, todayDate = todayDate, isPortuguese = isPortuguese) ?: return null
        save(context, snapshot)
        GystDailyBudgetWidgetProvider.updateAll(context)
        return snapshot
    }

    fun refreshFromKoin(
        context: Context,
        koin: Koin,
    ): Boolean {
        val mainStore = koin.getOrNull<MainStore>() ?: return false
        val state = mainStore.state.value
        if (state.summary == null) {
            GystDailyBudgetWidgetProvider.updateAll(context)
            return false
        }
        val effectiveLanguage =
            if (state.language.equals("system", ignoreCase = true)) {
                Locale.getDefault().language
            } else {
                state.language
            }
        val isPortuguese = effectiveLanguage.lowercase().startsWith("pt")
        return updateFromState(context, state, isPortuguese = isPortuguese) != null
    }

    internal fun buildSnapshot(
        state: MainState,
        todayDate: LocalDate,
        isPortuguese: Boolean,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): GystWidgetSnapshot? {
        val summary = state.summary ?: return null
        val activeCycleMonth = FinancialCycle.cycleMonthForDate(todayDate, state.cycleConfig)
        val (cycleStart, cycleEnd) = FinancialCycle.bounds(activeCycleMonth, state.cycleConfig)
        val (elapsedDays, totalDays) =
            FinancialCycle.elapsedAndTotalDays(activeCycleMonth, todayDate, state.cycleConfig)
        val safeTotalDays = totalDays.coerceAtLeast(1)
        val remainingDays = (safeTotalDays - elapsedDays + 1).coerceAtLeast(1)
        val remainingCents = summary.remainingTotalCents
        val dailySafeSpendCents =
            if (remainingCents > 0L) {
                remainingCents / remainingDays
            } else {
                0L
            }
        val progressPercent = ((elapsedDays.toLong() * 100L) / safeTotalDays.toLong()).toInt().coerceIn(0, 100)
        val nextDue =
            state.upcomingDues
                .filter { it.status == ScheduleStatus.DUE }
                .minByOrNull { it.dueDate }
        val nextDueTitle =
            nextDue?.let { item ->
                when (item.kind) {
                    com.samluiz.gyst.domain.model.ScheduleKind.SUBSCRIPTION ->
                        state.subscriptions.firstOrNull { it.id == item.refId }?.name
                    com.samluiz.gyst.domain.model.ScheduleKind.INSTALLMENT ->
                        state.installments.firstOrNull { it.id == item.refId }?.name
                    com.samluiz.gyst.domain.model.ScheduleKind.PLANNED ->
                        state.plannedExpenses.firstOrNull { it.id == item.refId }?.name
                }
            }?.trim()?.takeIf(String::isNotBlank)
        return GystWidgetSnapshot(
            hasData = true,
            dailySafeSpendCents = dailySafeSpendCents,
            remainingCents = remainingCents,
            cycleLabel = formatCycleLabel(cycleStart, cycleEnd, isPortuguese),
            cycleProgressPercent = progressPercent,
            elapsedDays = elapsedDays,
            totalDays = safeTotalDays,
            nextDueTitle = nextDueTitle,
            nextDueAmountCents = nextDue?.amountCents,
            nextDueDateLabel = nextDue?.dueDate?.let(::formatShortDate),
            updatedAtEpochMillis = nowEpochMillis,
        )
    }

    internal fun formatCycleLabel(
        start: LocalDate,
        end: LocalDate,
        isPortuguese: Boolean,
    ): String {
        val months = if (isPortuguese) PT_MONTHS else EN_MONTHS
        val startMonth = months[(start.monthNumber - 1).coerceIn(0, 11)]
        val endMonth = months[(end.monthNumber - 1).coerceIn(0, 11)]
        return "${start.dayOfMonth} $startMonth – ${end.dayOfMonth} $endMonth"
    }

    internal fun formatShortDate(date: LocalDate): String =
        "${date.dayOfMonth.toString().padStart(2, '0')}/${date.monthNumber.toString().padStart(2, '0')}"

    internal fun formatBrl(cents: Long): String = OpenFinanceActivityFormatter.formatBrlCents(cents)
}
