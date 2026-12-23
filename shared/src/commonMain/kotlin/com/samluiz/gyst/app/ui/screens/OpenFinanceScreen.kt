package com.samluiz.gyst.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.importer.StatementRowKind
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.openfinance.BrazilianBankBrand
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccount
import com.samluiz.gyst.domain.openfinance.OpenFinanceAccountType
import com.samluiz.gyst.domain.openfinance.OpenFinanceErrorCode
import com.samluiz.gyst.domain.openfinance.OpenFinanceItemInfo
import com.samluiz.gyst.domain.openfinance.OpenFinanceReviewItem
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncState
import com.samluiz.gyst.domain.openfinance.parseOpenFinanceItemIds
import kotlinx.coroutines.launch

@Composable
internal fun OpenFinanceRoute(
    s: AppStrings,
    service: OpenFinanceSyncService,
    ledgerMode: LedgerMode,
    categories: List<Category>,
    creditCards: List<CreditCard>,
    onBack: () -> Unit,
    onSetLedgerMode: (LedgerMode) -> Unit,
    onSetAutoImport: (Boolean) -> Unit,
    onSetLiveSync: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onSyncFullHistory: () -> Unit,
    onRebuildFromOpenFinance: () -> Unit,
    onReclassifyHistorical: () -> Unit = {},
    onSetItemBrand: (String, String?, String?) -> Unit = { _, _, _ -> },
    onImportCompleted: () -> Unit,
    showGuideInitially: Boolean = false,
) {
    val state by service.state.collectAsState()
    val scope = rememberCoroutineScope()

    OpenFinanceScreen(
        s = s,
        state = state,
        ledgerMode = ledgerMode,
        categories = categories,
        creditCards = creditCards,
        showGuideInitially = showGuideInitially,
        onBack = onBack,
        onSetLedgerMode = onSetLedgerMode,
        onSaveAndConnect = { clientId, secret, itemIdsRaw, autoImport, liveSync ->
            scope.launch {
                val ok =
                    service.saveConfigAndDiscoverAccounts(
                        clientId = clientId,
                        clientSecret = secret.takeIf(String::isNotBlank),
                        itemIds = parseOpenFinanceItemIds(itemIdsRaw),
                        autoImportWithoutReview = autoImport,
                        liveAutoSyncEnabled = liveSync,
                    )
                if (ok && liveSync) {
                    service.syncIfLiveEnabled(minIntervalSeconds = 0L)
                }
            }
        },
        onSetAutoImport = onSetAutoImport,
        onSetLiveSync = onSetLiveSync,
        onSetAccountEnabled = { id, enabled -> scope.launch { service.setAccountEnabled(id, enabled) } },
        onMapCreditCard = { accountId, cardId -> scope.launch { service.mapAccountCreditCard(accountId, cardId) } },
        onSetItemBrand = onSetItemBrand,
        onSyncNow = onSyncNow,
        onSyncFullHistory = onSyncFullHistory,
        onRebuildFromOpenFinance = onRebuildFromOpenFinance,
        onReclassifyHistorical = onReclassifyHistorical,
        onClearCredentials = { scope.launch { service.clearCredentials() } },
        onToggleReviewItem = service::toggleReviewItem,
        onSetAllReviewSelected = service::setAllReviewItemsSelected,
        onSelectReviewCategory = service::updateReviewItemCategory,
        onImportReview = {
            scope.launch {
                if (service.importSelectedReviewItems()) {
                    onImportCompleted()
                }
            }
        },
        onDismissReview = service::dismissPendingReview,
    )
}

@Composable
internal fun OpenFinanceScreen(
    s: AppStrings,
    state: OpenFinanceSyncState,
    ledgerMode: LedgerMode,
    categories: List<Category>,
    creditCards: List<CreditCard>,
    showGuideInitially: Boolean = false,
    onBack: () -> Unit,
    onSetLedgerMode: (LedgerMode) -> Unit,
    onSaveAndConnect: (String, String, String, Boolean, Boolean) -> Unit,
    onSetAutoImport: (Boolean) -> Unit,
    onSetLiveSync: (Boolean) -> Unit,
    onSetAccountEnabled: (String, Boolean) -> Unit,
    onMapCreditCard: (String, String?) -> Unit,
    onSetItemBrand: (String, String?, String?) -> Unit,
    onSyncNow: () -> Unit,
    onSyncFullHistory: () -> Unit,
    onRebuildFromOpenFinance: () -> Unit,
    onReclassifyHistorical: () -> Unit,
    onClearCredentials: () -> Unit,
    onToggleReviewItem: (String) -> Unit,
    onSetAllReviewSelected: (Boolean) -> Unit,
    onSelectReviewCategory: (String, String) -> Unit,
    onImportReview: () -> Unit,
    onDismissReview: () -> Unit,
) {
    val of = s.openFinance
    val config = state.config
    var clientId by remember(config.clientId) { mutableStateOf(config.clientId) }
    var clientSecret by remember { mutableStateOf("") }
    var itemIdsText by remember(config.itemIds) { mutableStateOf(config.itemIds.joinToString("\n")) }
    var showRebuildConfirm by remember { mutableStateOf(false) }
    var showPluggyGuide by remember(showGuideInitially, config.isConfigured) {
        mutableStateOf(showGuideInitially && !config.isConfigured)
    }
    var identifyingItem by remember { mutableStateOf<OpenFinanceItemInfo?>(null) }
    val categoryById = remember(categories) { categories.associateBy { it.id } }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconCompactButton(
                onClick = onBack,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = s.close,
                compact = true,
            )
            Text(
                of.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconCompactButton(
                onClick = { showPluggyGuide = true },
                icon = Icons.AutoMirrored.Filled.HelpOutline,
                contentDescription = s.v38.pluggyGuideButton,
                compact = true,
                subtle = true,
            )
            if (config.isConfigured) {
                CompactPrimaryButton(
                    text = if (state.isSyncing) of.syncing else of.syncNow,
                    loading = state.isSyncing,
                    enabled = !state.isSyncing && !state.isConnecting,
                    compact = true,
                    squared = true,
                    onClick = onSyncNow,
                )
            }
        }

        openFinanceErrorLabel(of, state.lastErrorCode)?.let { errorMsg ->
            Text(
                text =
                    state.lastErrorDetail
                        ?.takeIf(String::isNotBlank)
                        ?.let { "$errorMsg ($it)" }
                        ?: errorMsg,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        state.lastSummary?.let { summary ->
            val skippedTotal = summary.skippedDuplicates + summary.skippedNoise + summary.skippedInternalTransfers
            val baseText =
                of.summaryFormat
                    .replace("{exp}", summary.importedExpenses.toString())
                    .replace("{inc}", summary.importedIncomes.toString())
                    .replace("{dup}", skippedTotal.toString())
            val fullText =
                if (summary.reconciledCommitments > 0) {
                    baseText + of.reconciledSummarySuffix.replace("{rec}", summary.reconciledCommitments.toString())
                } else {
                    baseText
                }
            Text(
                text = fullText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.pendingReview.isNotEmpty()) {
                item {
                    OpenFinanceReviewCard(
                        s = s,
                        items = state.pendingReview,
                        categories = categories,
                        categoryById = categoryById,
                        onToggle = onToggleReviewItem,
                        onSetAllSelected = onSetAllReviewSelected,
                        onSelectCategory = onSelectReviewCategory,
                        onImport = onImportReview,
                        onDismiss = onDismissReview,
                    )
                }
            }

            item {
                PanelCard(title = of.modeTitle, icon = Icons.Default.Sync) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppToggleChip(
                            selected = ledgerMode == LedgerMode.MANUAL,
                            onClick = { onSetLedgerMode(LedgerMode.MANUAL) },
                            text = of.modeManual,
                        )
                        AppToggleChip(
                            selected = ledgerMode == LedgerMode.OPEN_FINANCE,
                            onClick = { onSetLedgerMode(LedgerMode.OPEN_FINANCE) },
                            text = of.modeOpenFinance,
                        )
                    }
                    Text(
                        if (ledgerMode == LedgerMode.OPEN_FINANCE) of.modeOpenFinanceHint else of.modeManualHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OpenFinanceToggleRow(
                        title = of.autoImportTitle,
                        hint = of.autoImportHint,
                        checked = config.autoImportWithoutReview,
                        onCheckedChange = onSetAutoImport,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                    OpenFinanceToggleRow(
                        title = of.liveSyncTitle,
                        hint = of.liveSyncHint,
                        checked = config.liveAutoSyncEnabled,
                        onCheckedChange = onSetLiveSync,
                    )
                    if (config.isConfigured) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CompactPrimaryButton(
                                text = of.syncFullHistory,
                                enabled = !state.isSyncing && !state.isConnecting,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = onSyncFullHistory,
                            )
                            CompactPrimaryButton(
                                text = s.v32.reclassifyHistory,
                                enabled = !state.isSyncing && !state.isConnecting,
                                compact = true,
                                subtle = true,
                                squared = true,
                                onClick = onReclassifyHistorical,
                            )
                        }
                        CompactPrimaryButton(
                            text = of.rebuildAction,
                            enabled = !state.isSyncing && !state.isConnecting,
                            compact = true,
                            subtle = true,
                            danger = true,
                            squared = true,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { showRebuildConfirm = true },
                        )
                    }
                }
            }

            item {
                PanelCard(
                    title = "Pluggy BYOK",
                    icon = Icons.Default.AccountBalance,
                    headerTrailing = {
                        CompactPrimaryButton(
                            text = s.v38.pluggyGuideButton,
                            compact = true,
                            subtle = config.isConfigured,
                            squared = true,
                            onClick = { showPluggyGuide = true },
                        )
                    },
                ) {
                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = { Text(of.clientIdLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = clientSecret,
                        onValueChange = { clientSecret = it },
                        label = { Text(of.clientSecretLabel) },
                        placeholder = {
                            if (config.hasClientSecret) Text(of.clientSecretSavedHint)
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = itemIdsText,
                        onValueChange = { itemIdsText = it },
                        label = { Text(of.itemIdsLabel) },
                        placeholder = { Text(of.itemIdsHint) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        of.localSecretNotice,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CompactPrimaryButton(
                            text = if (state.isConnecting) of.connecting else of.saveAndConnect,
                            loading = state.isConnecting,
                            enabled = !state.isConnecting && !state.isSyncing,
                            compact = true,
                            squared = true,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                onSaveAndConnect(
                                    clientId,
                                    clientSecret,
                                    itemIdsText,
                                    config.autoImportWithoutReview,
                                    config.liveAutoSyncEnabled,
                                )
                                clientSecret = ""
                            },
                        )
                        if (config.isConfigured) {
                            CompactPrimaryButton(
                                text = of.disconnect,
                                compact = true,
                                subtle = true,
                                danger = true,
                                squared = true,
                                onClick = {
                                    clientId = ""
                                    clientSecret = ""
                                    itemIdsText = ""
                                    onClearCredentials()
                                },
                            )
                        }
                    }
                }
            }

            if (state.accounts.isNotEmpty()) {
                item {
                    val uriHandler = LocalUriHandler.current
                    val anyNeedsRenewal =
                        state.items.any {
                            it.status.equals("CONSENT_EXPIRED", ignoreCase = true) ||
                                it.status.equals("LOGIN_ERROR", ignoreCase = true)
                        }
                    PanelCard(
                        title = of.connectedAccounts,
                        icon = Icons.Default.CreditCard,
                        headerTrailing = {
                            if (anyNeedsRenewal) {
                                CompactPrimaryButton(
                                    text = s.v3.renewInPluggy,
                                    compact = true,
                                    subtle = true,
                                    squared = true,
                                    onClick = { runCatching { uriHandler.openUri("https://passport.pluggy.ai") } },
                                )
                            }
                        },
                    ) {
                        if (state.items.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                state.items.forEach { item ->
                                    BankHealthPill(
                                        s = s,
                                        item = item,
                                        onClick = { identifyingItem = item },
                                    )
                                }
                            }
                            Text(
                                text = s.v31.identifyBankHint,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            HairlineDivider()
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.accounts.forEachIndexed { idx, account ->
                                OpenFinanceAccountRow(
                                    s = s,
                                    account = account,
                                    creditCards = creditCards,
                                    onToggleEnabled = { onSetAccountEnabled(account.id, it) },
                                    onSelectCreditCard = { onMapCreditCard(account.id, it) },
                                )
                                if (idx < state.accounts.lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPluggyGuide) {
        PluggyConnectionGuideDialog(
            s = s,
            onClose = { showPluggyGuide = false },
            onReadyToConnect = { showPluggyGuide = false },
        )
    }

    if (showRebuildConfirm) {
        AppDialog(
            title = of.rebuildTitle,
            onClose = { showRebuildConfirm = false },
            closeLabel = s.close,
            maxWidth = 440.dp,
            onDismissRequest = { showRebuildConfirm = false },
        ) {
            Text(
                of.rebuildConfirmBody,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CompactPrimaryButton(
                text = of.rebuildConfirmAction,
                compact = true,
                squared = true,
                danger = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    showRebuildConfirm = false
                    onRebuildFromOpenFinance()
                },
            )
        }
    }

    identifyingItem?.let { item ->
        var customLabel by remember(item) { mutableStateOf(item.customLabel.orEmpty()) }
        AppDialog(
            title = "${s.v31.identifyBankTitle} • ${item.itemId.take(8)}",
            onClose = { identifyingItem = null },
            closeLabel = s.close,
            maxWidth = 460.dp,
            onDismissRequest = { identifyingItem = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = s.v31.identifyBankHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BrazilianBankBrand.entries.forEach { brand ->
                        AppToggleChip(
                            selected = item.brandId == brand.id,
                            onClick = {
                                onSetItemBrand(item.itemId, brand.displayName, brand.id)
                                identifyingItem = null
                            },
                            text = brand.displayName,
                        )
                    }
                }
                CompactInput(
                    value = customLabel,
                    onValueChange = { customLabel = it },
                    label = s.v31.customBankLabel,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CompactPrimaryButton(
                        text = s.save,
                        compact = true,
                        squared = true,
                        enabled = customLabel.trim().isNotEmpty(),
                        onClick = {
                            onSetItemBrand(item.itemId, customLabel.trim(), item.brandId)
                            identifyingItem = null
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun OpenFinanceToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
            Text(
                hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.scale(0.82f),
            colors = appSwitchColors(),
        )
    }
}

@Composable
private fun OpenFinanceAccountRow(
    s: AppStrings,
    account: OpenFinanceAccount,
    creditCards: List<CreditCard>,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectCreditCard: (String?) -> Unit,
) {
    val of = s.openFinance
    var cardMenuOpen by remember { mutableStateOf(false) }
    val typeLabel = if (account.type == OpenFinanceAccountType.CREDIT) of.accountTypeCredit else of.accountTypeBank
    val selectedCardName =
        creditCards.firstOrNull { it.id == account.mappedCreditCardId }?.name ?: s.ledger.noCreditCard

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    "${account.institutionName} • ${account.name}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta =
                    buildString {
                        append(typeLabel)
                        account.number?.let { append(" • $it") }
                        account.balanceCents?.let { append(" • ${formatBrl(it)}") }
                    }
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = account.enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.scale(0.8f),
                colors = appSwitchColors(),
            )
        }
        if (account.type == OpenFinanceAccountType.CREDIT && creditCards.isNotEmpty() && account.enabled) {
            Box {
                CompactPrimaryButton(
                    text = "${of.linkedCard}: $selectedCardName",
                    compact = true,
                    subtle = true,
                    squared = true,
                    onClick = { cardMenuOpen = true },
                )
                DropdownMenu(
                    expanded = cardMenuOpen,
                    onDismissRequest = { cardMenuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(s.ledger.noCreditCard) },
                        onClick = {
                            cardMenuOpen = false
                            onSelectCreditCard(null)
                        },
                    )
                    creditCards.forEach { card ->
                        DropdownMenuItem(
                            text = { Text(card.name) },
                            onClick = {
                                cardMenuOpen = false
                                onSelectCreditCard(card.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenFinanceReviewCard(
    s: AppStrings,
    items: List<OpenFinanceReviewItem>,
    categories: List<Category>,
    categoryById: Map<String, Category>,
    onToggle: (String) -> Unit,
    onSetAllSelected: (Boolean) -> Unit,
    onSelectCategory: (String, String) -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val of = s.openFinance
    val selectedCount = items.count { it.selected }
    PanelCard(title = of.reviewTitle, icon = Icons.Default.Sync) {
        Text(
            of.reviewSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactPrimaryButton(
                text = s.statementImport.selectAll,
                compact = true,
                subtle = true,
                squared = true,
                onClick = { onSetAllSelected(true) },
            )
            CompactPrimaryButton(
                text = s.statementImport.clearSelection,
                compact = true,
                subtle = true,
                squared = true,
                onClick = { onSetAllSelected(false) },
            )
            CompactPrimaryButton(
                text = of.dismissReview,
                compact = true,
                subtle = true,
                danger = true,
                squared = true,
                onClick = onDismiss,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.take(60).forEachIndexed { index, item ->
                OpenFinanceReviewRow(
                    s = s,
                    item = item,
                    categories = categories,
                    categoryName = item.categoryId?.let { categoryById[it]?.name },
                    onToggle = { onToggle(item.transaction.externalId) },
                    onSelectCategory = { catId -> onSelectCategory(item.transaction.externalId, catId) },
                )
                if (index < minOf(items.size, 60) - 1) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                }
            }
        }
        CompactPrimaryButton(
            text = of.importSelected.replace("{count}", selectedCount.toString()),
            enabled = selectedCount > 0,
            compact = false,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onImport,
        )
    }
}

@Composable
private fun OpenFinanceReviewRow(
    s: AppStrings,
    item: OpenFinanceReviewItem,
    categories: List<Category>,
    categoryName: String?,
    onToggle: () -> Unit,
    onSelectCategory: (String) -> Unit,
) {
    var categoryMenuOpen by remember { mutableStateOf(false) }
    val tx = item.transaction
    val signedLabel =
        if (item.kind == StatementRowKind.EXPENSE) {
            "-${formatBrl(tx.amountCents)}"
        } else {
            "+${formatBrl(tx.amountCents)}"
        }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Checkbox(checked = item.selected, onCheckedChange = { onToggle() })
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                tx.description,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val badge =
                when {
                    item.isInternalTransfer -> " • ${s.openFinance.transferBadge}"
                    item.isPossibleDuplicate -> " • ${s.statementImport.possibleDuplicate}"
                    item.isInvoiceNoise -> " • ${s.openFinance.invoiceNoiseBadge}"
                    else -> ""
                }
            Text(
                "${formatLocalDateHuman(tx.date, s.languageCode)} • ${tx.institutionName}$badge",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.kind == StatementRowKind.EXPENSE && categories.isNotEmpty()) {
                Box {
                    CompactPrimaryButton(
                        text = categoryName ?: s.selectCategory,
                        compact = true,
                        subtle = true,
                        squared = true,
                        onClick = { categoryMenuOpen = true },
                    )
                    DropdownMenu(
                        expanded = categoryMenuOpen,
                        onDismissRequest = { categoryMenuOpen = false },
                    ) {
                        categories.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(cat.name) },
                                onClick = {
                                    categoryMenuOpen = false
                                    onSelectCategory(cat.id)
                                },
                            )
                        }
                    }
                }
            }
        }
        Text(
            signedLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color =
                if (item.kind == StatementRowKind.EXPENSE) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.primary
                },
        )
    }
}

internal fun openFinanceErrorLabel(
    of: OpenFinanceStrings,
    code: OpenFinanceErrorCode?,
): String? =
    when (code) {
        OpenFinanceErrorCode.NOT_CONFIGURED -> of.errorNotConfigured
        OpenFinanceErrorCode.INVALID_CREDENTIALS -> of.errorInvalidCredentials
        OpenFinanceErrorCode.NO_ITEMS -> of.errorNoItems
        OpenFinanceErrorCode.CONSENT_EXPIRED -> of.errorConsentExpired
        OpenFinanceErrorCode.NETWORK, OpenFinanceErrorCode.API_ERROR -> of.errorGeneric
        null -> null
    }
