package com.samluiz.gyst.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.service.NotificationPreferences

private val PREFERRED_HOUR_OPTIONS = listOf(8, 9, 12, 18, 20)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotificationsSettingsDialog(
    s: AppStrings,
    preferences: NotificationPreferences,
    hasNotificationPermission: Boolean,
    onRequestPermission: () -> Unit,
    onUpdatePreferences: (NotificationPreferences) -> Unit,
    onSendTest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val v38 = s.v38
    val palette = LocalGystPalette.current

    AppDialog(
        title = v38.notificationsCardTitle,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 460.dp,
        onDismissRequest = onDismiss,
    ) {
        if (!hasNotificationPermission) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = v38.notificationsPermissionMissing,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.warning,
                    modifier = Modifier.weight(1f),
                )
                CompactPrimaryButton(
                    text = v38.notificationsPermissionGrant,
                    compact = true,
                    squared = true,
                    onClick = onRequestPermission,
                )
            }
            HorizontalDivider(color = palette.hairline)
        }

        NotificationToggleRow(
            title = v38.notificationsOpenFinanceLabel,
            subtitle = v38.notificationsOpenFinanceHint,
            checked = preferences.openFinanceActivityEnabled,
            onCheckedChange = { onUpdatePreferences(preferences.copy(openFinanceActivityEnabled = it)) },
        )
        NotificationToggleRow(
            title = v38.notificationsDueRemindersLabel,
            subtitle = v38.notificationsDueRemindersHint,
            checked = preferences.dueRemindersEnabled,
            onCheckedChange = { onUpdatePreferences(preferences.copy(dueRemindersEnabled = it)) },
        )
        NotificationToggleRow(
            title = v38.notificationsPaceAlertsLabel,
            subtitle = v38.notificationsPaceAlertsHint,
            checked = preferences.paceAlertsEnabled,
            onCheckedChange = { onUpdatePreferences(preferences.copy(paceAlertsEnabled = it)) },
        )
        NotificationToggleRow(
            title = v38.notificationsWeeklyDigestLabel,
            subtitle = v38.notificationsWeeklyDigestHint,
            checked = preferences.weeklyDigestEnabled,
            onCheckedChange = { onUpdatePreferences(preferences.copy(weeklyDigestEnabled = it)) },
        )
        NotificationToggleRow(
            title = v38.notificationsCycleTurnoverLabel,
            subtitle = v38.notificationsCycleTurnoverHint,
            checked = preferences.cycleTurnoverEnabled,
            onCheckedChange = { onUpdatePreferences(preferences.copy(cycleTurnoverEnabled = it)) },
        )
        NotificationToggleRow(
            title = v38.notificationsPlannedIncomeLabel,
            subtitle = v38.notificationsPlannedIncomeHint,
            checked = preferences.plannedIncomeRemindersEnabled,
            onCheckedChange = { onUpdatePreferences(preferences.copy(plannedIncomeRemindersEnabled = it)) },
        )

        HorizontalDivider(color = palette.hairline)

        Text(
            text = v38.notificationsPreferredHourLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PREFERRED_HOUR_OPTIONS.forEach { hour ->
                val label = "${hour.toString().padStart(2, '0')}:00"
                AppToggleChip(
                    selected = preferences.preferredHour == hour,
                    onClick = { onUpdatePreferences(preferences.copy(preferredHour = hour)) },
                    text = label,
                )
            }
        }

        NotificationToggleRow(
            title = v38.notificationsQuietHoursLabel,
            subtitle = v38.notificationsQuietHoursHint,
            checked = preferences.quietHoursEnabled,
            onCheckedChange = { onUpdatePreferences(preferences.copy(quietHoursEnabled = it)) },
        )

        HorizontalDivider(color = palette.hairline)

        CompactPrimaryButton(
            text = v38.notificationsSendTestAction,
            compact = true,
            subtle = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onSendTest,
        )
    }
}

@Composable
private fun NotificationToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = appSwitchColors(),
            modifier = Modifier.scale(0.85f),
        )
    }
}
