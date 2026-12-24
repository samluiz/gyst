package com.samluiz.gyst.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionState
import com.samluiz.gyst.domain.service.GoogleSheetsErrorCode
import com.samluiz.gyst.presentation.MainState

@Composable
internal fun ProfileTab(
    s: AppStrings,
    state: MainState,
    automaticDetectionState: AutomaticTransactionDetectionState,
    onSetLanguage: (String) -> Unit,
    onSetTheme: (String) -> Unit,
    onSetFinancialCycle: (BudgetCycleMode, Int, String?) -> Unit = { _, _, _ -> },
    onSetIncludeRefundsAsIncome: (Boolean) -> Unit = {},
    onCheckForUpdates: () -> Unit,
    onStartUpdate: () -> Unit,
    onSignInGoogle: () -> Unit,
    onSignOutGoogle: () -> Unit,
    onSyncGoogleDrive: () -> Unit,
    onSetGoogleDriveAutoSync: (Boolean) -> Unit = {},
    onResolveGoogleDriveConflict: (com.samluiz.gyst.domain.service.SyncConflictResolution) -> Unit = {},
    onRestoreGoogleDrive: (Boolean) -> Unit,
    onSetEncryptedConfigBackupEnabled: (Boolean) -> Unit = {},
    onBackupEncryptedConfig: (String) -> Unit = {},
    onRestoreEncryptedConfig: (String) -> Unit = {},
    onSyncGoogleSheets: () -> Unit,
    onSetGoogleSheetsAutoSync: (Boolean) -> Unit,
    onOpenOpenFinance: () -> Unit,
    onSetLedgerMode: (LedgerMode) -> Unit,
    onSyncOpenFinance: () -> Unit,
    onSetOpenFinanceAutoImport: (Boolean) -> Unit,
    onSetOpenFinanceLiveSync: (Boolean) -> Unit,
    onResetLocalData: () -> Unit,
    onExportCsv: () -> Unit,
    onOpenAdvisor: () -> Unit,
    onOpenAutomaticDetectionSettings: () -> Unit,
    onOpenPendingSuggestions: () -> Unit,
    onOpenPluggyGuide: () -> Unit = {},
    onReopenOnboarding: () -> Unit = {},
    onUpdateNotificationPreferences: (com.samluiz.gyst.domain.service.NotificationPreferences) -> Unit = {},
    onSendTestNotification: () -> Unit = {},
    onRequestNotificationPermission: () -> Unit = {},
) {
    val google = state.googleSync
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }
    var showMcpGuide by remember { mutableStateOf(false) }
    var showNotificationsDialog by remember { mutableStateOf(false) }
    var showGoogleActions by remember { mutableStateOf(false) }
    var showEncryptedBackupDialog by remember { mutableStateOf(false) }
    var showEncryptedRestoreDialog by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        item {
            PanelCard(
                title = s.profile,
                icon = Icons.Default.Person,
                headerTrailing = {
                    if (google.isAvailable && google.isSignedIn) {
                        Box {
                            IconCompactButton(
                                onClick = { showGoogleActions = true },
                                icon = Icons.Default.MoreVert,
                                contentDescription = s.settings,
                                compact = true,
                                subtle = true,
                            )
                            DropdownMenu(
                                expanded = showGoogleActions,
                                onDismissRequest = { showGoogleActions = false },
                                modifier =
                                    Modifier
                                        .widthIn(min = 190.dp, max = 260.dp)
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)),
                            ) {
                                DropdownMenuItem(
                                    text = { Text(s.syncDrive) },
                                    enabled = !google.isSyncing,
                                    onClick = {
                                        showGoogleActions = false
                                        onSyncGoogleDrive()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(s.restoreDrive) },
                                    enabled = !google.isSyncing,
                                    onClick = {
                                        showGoogleActions = false
                                        showRestoreConfirm = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(s.logoutGoogle) },
                                    onClick = {
                                        showGoogleActions = false
                                        onSignOutGoogle()
                                    },
                                )
                            }
                        }
                    }
                },
            ) {
                ProfileIdentitySection(
                    s = s,
                    name = google.accountName,
                    email = google.accountEmail,
                    photoUrl = google.accountPhotoUrl,
                    google = google,
                    onSignInGoogle = onSignInGoogle,
                    onSetAutoSyncEnabled = onSetGoogleDriveAutoSync,
                    onResolveConflict = onResolveGoogleDriveConflict,
                )
            }
        }
        // Group 1: Essencial
        item {
            ProfileSectionEyebrow(label = s.v38.profileGroupEssential)
        }
        item {
            PanelCard(title = s.theme, icon = Icons.Default.Settings) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = s.language,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppToggleChip(selected = state.language == "system", onClick = { onSetLanguage("system") }, text = s.system)
                        AppToggleChip(selected = state.language == "pt", onClick = { onSetLanguage("pt") }, text = "PT")
                        AppToggleChip(selected = state.language == "en", onClick = { onSetLanguage("en") }, text = "EN")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                ThemeSwatchGrid(
                    selectedThemeId = state.themeMode,
                    onSelectTheme = onSetTheme,
                    labelForPreset = { preset -> themePresetLabel(preset, s) },
                )
            }
        }
        item {
            FinancialCycleCard(
                s = s,
                currentMonth = state.currentMonth,
                cycleConfig = state.cycleConfig,
                onSelectCycle = onSetFinancialCycle,
            )
        }
        // Group 2: Conexões & Backup
        item {
            ProfileSectionEyebrow(label = s.v38.profileGroupConnections)
        }
        item {
            OpenFinanceCard(
                s = s,
                state = state,
                onSetLedgerMode = onSetLedgerMode,
                onConfigure = onOpenOpenFinance,
                onOpenPluggyGuide = onOpenPluggyGuide,
                onSyncNow = onSyncOpenFinance,
                onSetAutoImport = onSetOpenFinanceAutoImport,
                onSetLiveSync = onSetOpenFinanceLiveSync,
            )
        }
        if (google.isAvailable && google.isSignedIn) {
            item {
                EncryptedConfigBackupCard(
                    s = s,
                    state = state,
                    onSetEnabled = onSetEncryptedConfigBackupEnabled,
                    onOpenBackupDialog = { showEncryptedBackupDialog = true },
                    onOpenRestoreDialog = { showEncryptedRestoreDialog = true },
                )
            }
        }
        if (google.isAvailable) {
            item {
                GoogleSheetsCard(
                    s = s,
                    state = state,
                    onSyncGoogleSheets = onSyncGoogleSheets,
                    onSetAutoSync = onSetGoogleSheetsAutoSync,
                )
            }
        }
        if (state.notificationsSupported || automaticDetectionState.isSupported) {
            item {
                val prefs = state.notificationPreferences
                val enabledCount =
                    listOf(
                        prefs.openFinanceActivityEnabled,
                        prefs.dueRemindersEnabled,
                        prefs.paceAlertsEnabled,
                        prefs.weeklyDigestEnabled,
                        prefs.cycleTurnoverEnabled,
                        prefs.plannedIncomeRemindersEnabled,
                    ).count { it }
                val summaryLabel =
                    if (enabledCount > 0) {
                        s.v38.notificationsActiveCount
                            .replace("{count}", enabledCount.toString())
                            .replace("{hour}", prefs.preferredHour.toString().padStart(2, '0'))
                    } else {
                        s.v38.notificationsAllMuted
                    }
                PanelCard(
                    title = s.v38.notificationsCardTitle,
                    icon = Icons.Default.Notifications,
                    headerTrailing = {
                        if (automaticDetectionState.pendingSuggestions.isNotEmpty()) {
                            Text(
                                s.automaticDetection.pendingCount.replace(
                                    "{count}",
                                    automaticDetectionState.pendingSuggestions.size.toString(),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                ) {
                    if (state.notificationsSupported) {
                        Text(
                            text = summaryLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CompactPrimaryButton(
                            text = s.v38.notificationsConfigureAction,
                            compact = true,
                            subtle = true,
                            squared = true,
                            onClick = { showNotificationsDialog = true },
                        )
                    }
                    if (automaticDetectionState.isSupported) {
                        if (state.notificationsSupported) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        }
                        Text(
                            text = s.automaticDetection.entryHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CompactPrimaryButton(
                                text = s.automaticDetection.settingsTitle,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = onOpenAutomaticDetectionSettings,
                            )
                            if (automaticDetectionState.pendingSuggestions.isNotEmpty()) {
                                CompactPrimaryButton(
                                    text = s.automaticDetection.reviewSuggestion,
                                    compact = true,
                                    squared = true,
                                    onClick = onOpenPendingSuggestions,
                                )
                            }
                        }
                    }
                }
            }
        }
        // Group 3: Avançado (collapsible accordion, collapsed by default)
        item {
            PanelCard(
                title = s.v38.profileGroupAdvanced,
                icon = Icons.Default.Settings,
                headerTrailing = {
                    IconCompactButton(
                        onClick = { advancedExpanded = !advancedExpanded },
                        icon = if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = s.v38.profileGroupAdvanced,
                        compact = true,
                        subtle = true,
                    )
                },
            ) {
                Text(
                    text = s.v38.profileGroupAdvancedHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { advancedExpanded = !advancedExpanded }
                            .padding(vertical = 2.dp),
                )
                AnimatedVisibility(visible = advancedExpanded) {
                    val legalUriHandler = LocalUriHandler.current
                    val legalLang = if (s.languageCode.equals("pt", ignoreCase = true)) "pt" else "en"
                    val update = state.appUpdate
                    val updateStatus = appUpdateStatusVisual(update, s)
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        // Refund income toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = s.v38.includeRefundsTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = s.v38.includeRefundsHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.includeRefundsAsIncome,
                                onCheckedChange = onSetIncludeRefundsAsIncome,
                                colors = appSwitchColors(),
                                modifier = Modifier.scale(0.85f),
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        // Advisor, MCP, Export & Onboarding actions
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompactPrimaryButton(
                                text = s.replan.aiShortcutAction,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = onOpenAdvisor,
                            )
                            CompactPrimaryButton(
                                text = s.mcp.openGuideButton,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = { showMcpGuide = true },
                            )
                            CompactPrimaryButton(
                                text = s.replan.exportCsvAction,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = onExportCsv,
                            )
                            CompactPrimaryButton(
                                text = s.v38.onboardingReviewFromProfile,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = onReopenOnboarding,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        // Legal links
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompactPrimaryButton(
                                text = s.v38.privacyPolicy,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = {
                                    runCatching {
                                        legalUriHandler.openUri("https://gyst.samluiz.com/legal/privacy-policy.html?lang=$legalLang")
                                    }
                                },
                            )
                            CompactPrimaryButton(
                                text = s.v38.termsOfService,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = {
                                    runCatching {
                                        legalUriHandler.openUri("https://gyst.samluiz.com/legal/terms-of-service.html?lang=$legalLang")
                                    }
                                },
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        // App version & updates
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "${s.appVersion}: v${BuildInfo.VERSION_NAME}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                val secondaryLine =
                                    when {
                                        update.isChecking -> s.updateStatusChecking
                                        update.isDownloading ->
                                            update.downloadProgressPercent?.let { "${s.updateDownloading}: $it%" }
                                                ?: s.updateDownloading
                                        update.isUpdateAvailable && update.latestVersion != null ->
                                            "${s.latestVersion}: v${update.latestVersion}"
                                        else -> updateStatus.label
                                    }
                                Text(
                                    secondaryLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (update.isChecking) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    IconCompactButton(
                                        onClick = onCheckForUpdates,
                                        icon = Icons.Default.Refresh,
                                        contentDescription = s.checkUpdates,
                                        enabled = update.isAvailable,
                                        compact = true,
                                        subtle = true,
                                    )
                                }
                                IconCompactButton(
                                    onClick = { showLicenses = true },
                                    icon = Icons.Default.Info,
                                    contentDescription = s.viewLicenses,
                                    compact = true,
                                    subtle = true,
                                )
                            }
                        }
                        if (update.lastError != null) {
                            Text(
                                update.lastError.ifBlank { s.updateCheckFailed },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (update.requiresInstallPermission) {
                            Text(
                                s.updateInstallPermission,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (update.isUpdateAvailable && update.downloadUrl != null) {
                            CompactPrimaryButton(
                                text =
                                    when {
                                        update.isDownloading -> s.updateDownloading
                                        update.isUpdateDownloaded -> s.updateInstall
                                        else -> s.updateNow
                                    },
                                enabled = !update.isDownloading,
                                loading = update.isDownloading,
                                compact = true,
                                squared = true,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = onStartUpdate,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.error.copy(alpha = 0.25f))
                        // Danger zone / Reset
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                s.resetLocalDataDescription,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.9f),
                            )
                            CompactPrimaryButton(
                                text = s.resetLocalData,
                                compact = true,
                                squared = true,
                                subtle = true,
                                danger = true,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { showResetConfirm = true },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRestoreConfirm) {
        AppDialog(
            title = "Google Drive",
            onClose = { showRestoreConfirm = false },
            closeLabel = s.close,
            maxWidth = 420.dp,
            onDismissRequest = { showRestoreConfirm = false },
        ) {
            Text(
                s.restoreConfirm,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CompactPrimaryButton(
                s.restoreDrive,
                compact = true,
                squared = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    showRestoreConfirm = false
                    onRestoreGoogleDrive(true)
                },
            )
        }
    }

    if (showNotificationsDialog) {
        NotificationsSettingsDialog(
            s = s,
            preferences = state.notificationPreferences,
            hasNotificationPermission = automaticDetectionState.applicationNotificationsEnabled,
            onRequestPermission = onRequestNotificationPermission,
            onUpdatePreferences = onUpdateNotificationPreferences,
            onSendTest = onSendTestNotification,
            onDismiss = { showNotificationsDialog = false },
        )
    }

    if (showMcpGuide) {
        ConnectAiMcpGuideDialog(
            s = s,
            onDismiss = { showMcpGuide = false },
        )
    }

    if (showLicenses) {
        AppDialog(
            title = s.openSourceLicenses,
            onClose = { showLicenses = false },
            closeLabel = s.close,
            maxWidth = 520.dp,
            onDismissRequest = { showLicenses = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OpenSourceLibraries.entries.forEach { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text(item.license, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(item.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (item != OpenSourceLibraries.entries.last()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        AppDialog(
            title = s.resetLocalData,
            onClose = { showResetConfirm = false },
            closeLabel = s.close,
            maxWidth = 420.dp,
            onDismissRequest = { showResetConfirm = false },
        ) {
            Text(
                s.resetLocalDataConfirm,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CompactPrimaryButton(
                text = s.delete,
                compact = true,
                squared = true,
                subtle = true,
                danger = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    showResetConfirm = false
                    onResetLocalData()
                },
            )
        }
    }

    if (showEncryptedBackupDialog) {
        EncryptedConfigPassphraseDialog(
            strings = s.encryptedConfigBackup,
            closeLabel = s.close,
            isBackup = true,
            onConfirm = { passphrase ->
                showEncryptedBackupDialog = false
                onBackupEncryptedConfig(passphrase)
            },
            onDismiss = { showEncryptedBackupDialog = false },
        )
    }

    if (showEncryptedRestoreDialog) {
        EncryptedConfigPassphraseDialog(
            strings = s.encryptedConfigBackup,
            closeLabel = s.close,
            isBackup = false,
            onConfirm = { passphrase ->
                showEncryptedRestoreDialog = false
                onRestoreEncryptedConfig(passphrase)
            },
            onDismiss = { showEncryptedRestoreDialog = false },
        )
    }
}

@Composable
private fun EncryptedConfigBackupCard(
    s: AppStrings,
    state: MainState,
    onSetEnabled: (Boolean) -> Unit,
    onOpenBackupDialog: () -> Unit,
    onOpenRestoreDialog: () -> Unit,
) {
    val cfg = s.encryptedConfigBackup
    PanelCard(title = cfg.title, icon = Icons.Default.Lock) {
        Text(
            text = cfg.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = cfg.enableToggle,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = state.encryptedConfigBackupEnabled,
                onCheckedChange = onSetEnabled,
                enabled = !state.isEncryptedConfigBackupInProgress,
                colors = appSwitchColors(),
                modifier = Modifier.scale(0.85f),
            )
        }
        AnimatedVisibility(visible = state.encryptedConfigBackupEnabled) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactPrimaryButton(
                    text = if (state.isEncryptedConfigBackupInProgress) cfg.working else cfg.backupNow,
                    compact = true,
                    squared = true,
                    enabled = !state.isEncryptedConfigBackupInProgress,
                    onClick = onOpenBackupDialog,
                )
                CompactPrimaryButton(
                    text = cfg.restoreNow,
                    compact = true,
                    squared = true,
                    subtle = true,
                    enabled = !state.isEncryptedConfigBackupInProgress,
                    onClick = onOpenRestoreDialog,
                )
            }
        }
        state.encryptedConfigBackupStatus?.let { status ->
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        state.encryptedConfigBackupError?.let { error ->
            Text(
                text = error,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun EncryptedConfigPassphraseDialog(
    strings: EncryptedConfigBackupStrings,
    closeLabel: String,
    isBackup: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    AppDialog(
        title = if (isBackup) strings.backupDialogTitle else strings.restoreDialogTitle,
        onClose = onDismiss,
        closeLabel = closeLabel,
        maxWidth = 420.dp,
        onDismissRequest = onDismiss,
    ) {
        Text(
            text = strings.passphraseHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = passphrase,
            onValueChange = {
                passphrase = it
                validationError = null
            },
            label = { Text(strings.passphraseLabel) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (isBackup) {
            OutlinedTextField(
                value = confirmation,
                onValueChange = {
                    confirmation = it
                    validationError = null
                },
                label = { Text(strings.confirmPassphraseLabel) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        validationError?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        CompactPrimaryButton(
            text = if (isBackup) strings.backupNow else strings.restoreNow,
            compact = true,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                when {
                    passphrase.isBlank() -> validationError = strings.passphraseRequired
                    isBackup && passphrase != confirmation -> validationError = strings.passphraseMismatch
                    else -> onConfirm(passphrase)
                }
            },
        )
    }
}

@Composable
private fun GoogleSheetsCard(
    s: AppStrings,
    state: MainState,
    onSyncGoogleSheets: () -> Unit,
    onSetAutoSync: (Boolean) -> Unit,
) {
    val sheets = state.googleSheets
    val gs = s.googleSheets
    val uriHandler = LocalUriHandler.current
    val errorLabel =
        when (sheets.lastErrorCode) {
            GoogleSheetsErrorCode.NOT_SIGNED_IN -> gs.errorNotSignedIn
            GoogleSheetsErrorCode.SCOPE_REQUIRED -> gs.errorScopeRequired
            GoogleSheetsErrorCode.SESSION_EXPIRED -> gs.errorSessionExpired
            GoogleSheetsErrorCode.API_NOT_ENABLED -> gs.errorApiDisabled
            GoogleSheetsErrorCode.NETWORK, GoogleSheetsErrorCode.API_ERROR -> gs.errorGeneric
            null -> null
        }

    PanelCard(title = gs.title, icon = Icons.Default.TableChart) {
        Text(
            if (state.googleSync.isSignedIn) gs.subtitle else gs.signInHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        sheets.lastSyncedAtIso?.let { iso ->
            Text(
                "${gs.lastSynced}: ${formatInstantHuman(iso, s.languageCode)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        errorLabel?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (state.googleSync.isSignedIn) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactPrimaryButton(
                    text = if (sheets.isSyncing) gs.syncing else gs.syncNow,
                    loading = sheets.isSyncing,
                    enabled = !sheets.isSyncing,
                    compact = true,
                    squared = true,
                    onClick = onSyncGoogleSheets,
                )
                sheets.spreadsheetUrl?.let { url ->
                    CompactPrimaryButton(
                        text = gs.openSheet,
                        compact = true,
                        subtle = true,
                        squared = true,
                        onClick = { runCatching { uriHandler.openUri(url) } },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    gs.autoSyncLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Switch(
                    checked = sheets.autoSyncEnabled,
                    onCheckedChange = onSetAutoSync,
                    modifier = Modifier.scale(0.82f),
                    colors = appSwitchColors(),
                )
            }
        }
    }
}

@Composable
private fun ProfileSectionEyebrow(label: String) {
    Text(
        text = label.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
    )
}

@Composable
private fun FinancialCycleCard(
    s: AppStrings,
    currentMonth: com.samluiz.gyst.domain.model.YearMonth,
    cycleConfig: FinancialCycleConfig,
    onSelectCycle: (BudgetCycleMode, Int, String?) -> Unit,
) {
    val c = s.v31
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var customDayText by remember(cycleConfig.customDay) { mutableStateOf(cycleConfig.customDay.toString()) }
    val primaryModes =
        remember {
            setOf(
                BudgetCycleMode.CALENDAR_MONTH,
                BudgetCycleMode.LAST_BUSINESS_DAY,
                BudgetCycleMode.PENULTIMATE_BUSINESS_DAY,
                BudgetCycleMode.FIFTH_BUSINESS_DAY,
            )
        }
    var showOtherDays by remember(cycleConfig.mode) { mutableStateOf(cycleConfig.mode !in primaryModes) }
    val parsedDay = customDayText.toIntOrNull()
    val isValidDay = parsedDay != null && parsedDay in 1..31
    val isDirtyDay = isValidDay && (cycleConfig.mode != BudgetCycleMode.CUSTOM_DAY || parsedDay != cycleConfig.customDay)
    val saveCustomDay = {
        val day = parsedDay?.coerceIn(1, 31)
        if (day != null) {
            focusManager.clearFocus()
            keyboardController?.hide()
            onSelectCycle(
                BudgetCycleMode.CUSTOM_DAY,
                day,
                c.cycleCustomDaySavedToast.replace("{day}", day.toString()),
            )
        }
    }
    val (cycleStart, cycleEnd) = remember(currentMonth, cycleConfig) { FinancialCycle.bounds(currentMonth, cycleConfig) }
    val crossYear = cycleStart.year != cycleEnd.year
    val rangePreview =
        "${formatLocalDateShort(cycleStart, s.languageCode, includeYear = crossYear)} – " +
            formatLocalDateShort(cycleEnd, s.languageCode, includeYear = crossYear)

    PanelCard(
        title = c.cycleSectionTitle,
        icon = Icons.Default.CalendarMonth,
    ) {
        Text(
            text = c.cycleSectionSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StatusPill(
            label = c.cycleCurrentRange.replace("{range}", rangePreview),
            accentColor = MaterialTheme.colorScheme.primary,
            showDot = false,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val primaryPresets =
                listOf(
                    BudgetCycleMode.CALENDAR_MONTH to c.cycleCalendarMonth,
                    BudgetCycleMode.LAST_BUSINESS_DAY to c.cycleLastBusinessDay,
                    BudgetCycleMode.PENULTIMATE_BUSINESS_DAY to c.cyclePenultimateBusinessDay,
                    BudgetCycleMode.FIFTH_BUSINESS_DAY to c.cycleFifthBusinessDay,
                )
            primaryPresets.forEach { (mode, label) ->
                AppToggleChip(
                    selected = cycleConfig.mode == mode,
                    onClick = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        showOtherDays = false
                        val day = parsedDay?.coerceIn(1, 31) ?: cycleConfig.customDay
                        onSelectCycle(mode, day, c.cycleSavedToast.replace("{cycle}", label))
                    },
                    text = label,
                )
            }
            AppToggleChip(
                selected = showOtherDays || cycleConfig.mode !in primaryModes,
                onClick = { showOtherDays = !showOtherDays },
                text = s.v38.cycleOtherDayTrigger,
            )
        }
        AnimatedVisibility(visible = showOtherDays) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val secondaryPresets =
                        listOf(
                            BudgetCycleMode.LAST_CALENDAR_DAY to c.cycleLastCalendarDay,
                            BudgetCycleMode.DAY_25_BUSINESS to c.cycleDay25,
                            BudgetCycleMode.DAY_20_BUSINESS to c.cycleDay20,
                            BudgetCycleMode.DAY_15_BUSINESS to c.cycleDay15,
                            BudgetCycleMode.DAY_10_BUSINESS to c.cycleDay10,
                            BudgetCycleMode.DAY_5_BUSINESS to c.cycleDay5,
                            BudgetCycleMode.CUSTOM_DAY to c.cycleCustomDay,
                        )
                    secondaryPresets.forEach { (mode, label) ->
                        AppToggleChip(
                            selected = cycleConfig.mode == mode,
                            onClick = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                val day = parsedDay?.coerceIn(1, 31) ?: cycleConfig.customDay
                                val confirmation =
                                    if (mode == BudgetCycleMode.CUSTOM_DAY) {
                                        c.cycleCustomDaySavedToast.replace("{day}", day.toString())
                                    } else {
                                        c.cycleSavedToast.replace("{cycle}", label)
                                    }
                                onSelectCycle(mode, day, confirmation)
                            },
                            text = label,
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = c.cycleCustomDayLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactInput(
                            value = customDayText,
                            onValueChange = { customDayText = it.filter(Char::isDigit).take(2) },
                            label = "",
                            isError = customDayText.isNotBlank() && !isValidDay,
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                            onImeAction = saveCustomDay,
                            modifier = Modifier.weight(1f),
                        )
                        CompactPrimaryButton(
                            text = s.save,
                            compact = true,
                            squared = true,
                            subtle = !isDirtyDay && isValidDay,
                            enabled = isValidDay,
                            onClick = saveCustomDay,
                        )
                    }
                    if (customDayText.isNotBlank() && !isValidDay) {
                        Text(
                            text = c.cycleCustomDayRangeError,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
        Text(
            text = c.cycleHolidaysNote,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OpenFinanceCard(
    s: AppStrings,
    state: MainState,
    onSetLedgerMode: (LedgerMode) -> Unit,
    onConfigure: () -> Unit,
    onOpenPluggyGuide: () -> Unit,
    onSyncNow: () -> Unit,
    onSetAutoImport: (Boolean) -> Unit,
    onSetLiveSync: (Boolean) -> Unit,
) {
    val ofState = state.openFinance
    val of = s.openFinance
    val activeAccountsCount = ofState.accounts.count { it.enabled }

    PanelCard(
        title = of.title,
        icon = Icons.Default.AccountBalance,
        headerTrailing = {
            if (activeAccountsCount > 0) {
                Text(
                    of.accountsCount.replace("{count}", activeAccountsCount.toString()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
    ) {
        Text(
            of.modeTitle,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppToggleChip(
                selected = state.ledgerMode == LedgerMode.MANUAL,
                onClick = { onSetLedgerMode(LedgerMode.MANUAL) },
                text = of.modeManual,
            )
            AppToggleChip(
                selected = state.ledgerMode == LedgerMode.OPEN_FINANCE,
                onClick = { onSetLedgerMode(LedgerMode.OPEN_FINANCE) },
                text = of.modeOpenFinance,
            )
        }
        Text(
            if (state.ledgerMode == LedgerMode.OPEN_FINANCE) of.modeOpenFinanceHint else of.modeManualHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (ofState.items.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ofState.items.forEach { item ->
                    BankHealthPill(s = s, item = item)
                }
            }
        }
        ofState.lastSyncedAtIso?.let { iso ->
            Text(
                "${of.lastSynced}: ${formatInstantHuman(iso, s.languageCode)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        openFinanceErrorLabel(of, ofState.lastErrorCode)?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (ofState.config.isConfigured) {
                CompactPrimaryButton(
                    text = if (ofState.isSyncing) of.syncing else of.syncNow,
                    loading = ofState.isSyncing,
                    enabled = !ofState.isSyncing && !ofState.isConnecting,
                    compact = true,
                    squared = true,
                    onClick = onSyncNow,
                )
            }
            CompactPrimaryButton(
                text = of.configure,
                compact = true,
                subtle = ofState.config.isConfigured,
                squared = true,
                onClick = onConfigure,
            )
            if (!ofState.config.isConfigured) {
                CompactPrimaryButton(
                    text = s.v38.pluggyGuideButton,
                    compact = true,
                    subtle = true,
                    squared = true,
                    onClick = onOpenPluggyGuide,
                )
            }
        }
        if (ofState.config.isConfigured) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    of.autoImportTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = ofState.config.autoImportWithoutReview,
                    onCheckedChange = onSetAutoImport,
                    modifier = Modifier.scale(0.82f),
                    colors = appSwitchColors(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    of.liveSyncTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = ofState.config.liveAutoSyncEnabled,
                    onCheckedChange = onSetLiveSync,
                    modifier = Modifier.scale(0.82f),
                    colors = appSwitchColors(),
                )
            }
        }
    }
}

private fun themePresetLabel(
    preset: GystThemePreset,
    s: AppStrings,
): String =
    when (preset) {
        GystThemePreset.OBSIDIAN_BRASS -> s.v3.themeObsidianBrass
        GystThemePreset.PAPER_EDITORIAL -> s.v3.themePaperEditorial
        GystThemePreset.MIDNIGHT_SLATE -> s.v3.themeMidnightSlate
        GystThemePreset.MATCHA_SAGE -> s.v3.themeMatchaSage
        GystThemePreset.NORDIC_ESPRESSO -> s.v3.themeNordicEspresso
        GystThemePreset.OLED_PITCH -> s.v3.themeOledPitch
    }
