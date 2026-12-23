package com.samluiz.gyst.domain.service

import com.samluiz.gyst.domain.repository.SettingsRepository

enum class FinancialNotificationCategory {
    DUE_REMINDER,
    PACE_AND_CAP,
    WEEKLY_DIGEST,
    CYCLE_TURNOVER,
    PLANNED_INCOME,
    SUBSCRIPTION_PRICE_HIKE,
    DUPLICATE_CHARGE,
}

data class NotificationPreferences(
    val openFinanceActivityEnabled: Boolean = true,
    val dueRemindersEnabled: Boolean = true,
    val paceAlertsEnabled: Boolean = true,
    val weeklyDigestEnabled: Boolean = true,
    val cycleTurnoverEnabled: Boolean = true,
    val plannedIncomeRemindersEnabled: Boolean = true,
    val preferredHour: Int = 9,
    val quietHoursEnabled: Boolean = true,
) {
    val anyReminderEnabled: Boolean
        get() =
            dueRemindersEnabled ||
                paceAlertsEnabled ||
                weeklyDigestEnabled ||
                cycleTurnoverEnabled ||
                plannedIncomeRemindersEnabled
}

object NotificationSettingKeys {
    const val OPEN_FINANCE_ACTIVITY = "notifications.open_finance_activity"
    const val DUE_REMINDERS = "notifications.due_reminders"
    const val PACE_ALERTS = "notifications.pace_alerts"
    const val WEEKLY_DIGEST = "notifications.weekly_digest"
    const val CYCLE_TURNOVER = "notifications.cycle_turnover"
    const val PLANNED_INCOME_REMINDERS = "notifications.planned_income_reminders"
    const val PREFERRED_HOUR = "notifications.preferred_hour"
    const val QUIET_HOURS = "notifications.quiet_hours"
    const val SENT_KEYS = "notifications.sent_keys"
}

data class FinancialNotificationCandidate(
    val dedupKey: String,
    val category: FinancialNotificationCategory,
    val title: String,
    val body: String,
    val targetTab: String = "SUMMARY",
)

interface FinancialReminderDispatcher {
    val isSupported: Boolean

    suspend fun dispatch(notifications: List<FinancialNotificationCandidate>): Int

    suspend fun sendTestNotification(
        title: String,
        body: String,
    ): Boolean

    fun scheduleBackgroundChecks() {}
}

class UnsupportedFinancialReminderDispatcher : FinancialReminderDispatcher {
    override val isSupported: Boolean = false

    override suspend fun dispatch(notifications: List<FinancialNotificationCandidate>): Int = 0

    override suspend fun sendTestNotification(
        title: String,
        body: String,
    ): Boolean = false
}

object NotificationPreferencesStore {
    private const val MAX_SENT_KEYS = 150

    suspend fun load(settingsRepository: SettingsRepository): NotificationPreferences =
        NotificationPreferences(
            openFinanceActivityEnabled = settingsRepository.getString(NotificationSettingKeys.OPEN_FINANCE_ACTIVITY) != "false",
            dueRemindersEnabled = settingsRepository.getString(NotificationSettingKeys.DUE_REMINDERS) != "false",
            paceAlertsEnabled = settingsRepository.getString(NotificationSettingKeys.PACE_ALERTS) != "false",
            weeklyDigestEnabled = settingsRepository.getString(NotificationSettingKeys.WEEKLY_DIGEST) != "false",
            cycleTurnoverEnabled = settingsRepository.getString(NotificationSettingKeys.CYCLE_TURNOVER) != "false",
            plannedIncomeRemindersEnabled =
                settingsRepository.getString(NotificationSettingKeys.PLANNED_INCOME_REMINDERS) != "false",
            preferredHour =
                settingsRepository.getString(NotificationSettingKeys.PREFERRED_HOUR)
                    ?.toIntOrNull()
                    ?.coerceIn(7, 21)
                    ?: 9,
            quietHoursEnabled = settingsRepository.getString(NotificationSettingKeys.QUIET_HOURS) != "false",
        )

    suspend fun save(
        settingsRepository: SettingsRepository,
        prefs: NotificationPreferences,
    ) {
        settingsRepository.setString(NotificationSettingKeys.OPEN_FINANCE_ACTIVITY, prefs.openFinanceActivityEnabled.toString())
        settingsRepository.setString(NotificationSettingKeys.DUE_REMINDERS, prefs.dueRemindersEnabled.toString())
        settingsRepository.setString(NotificationSettingKeys.PACE_ALERTS, prefs.paceAlertsEnabled.toString())
        settingsRepository.setString(NotificationSettingKeys.WEEKLY_DIGEST, prefs.weeklyDigestEnabled.toString())
        settingsRepository.setString(NotificationSettingKeys.CYCLE_TURNOVER, prefs.cycleTurnoverEnabled.toString())
        settingsRepository.setString(
            NotificationSettingKeys.PLANNED_INCOME_REMINDERS,
            prefs.plannedIncomeRemindersEnabled.toString(),
        )
        settingsRepository.setString(NotificationSettingKeys.PREFERRED_HOUR, prefs.preferredHour.coerceIn(7, 21).toString())
        settingsRepository.setString(NotificationSettingKeys.QUIET_HOURS, prefs.quietHoursEnabled.toString())
    }

    suspend fun readSentKeys(settingsRepository: SettingsRepository): Set<String> =
        settingsRepository.getString(NotificationSettingKeys.SENT_KEYS)
            .orEmpty()
            .split('|')
            .mapNotNull { it.trim().takeIf(String::isNotBlank) }
            .toSet()

    suspend fun recordSentKeys(
        settingsRepository: SettingsRepository,
        newKeys: Collection<String>,
    ) {
        if (newKeys.isEmpty()) return
        val existing =
            settingsRepository.getString(NotificationSettingKeys.SENT_KEYS)
                .orEmpty()
                .split('|')
                .mapNotNull { it.trim().takeIf(String::isNotBlank) }
        val merged = (existing + newKeys).distinct().takeLast(MAX_SENT_KEYS)
        settingsRepository.setString(NotificationSettingKeys.SENT_KEYS, merged.joinToString("|"))
    }
}
