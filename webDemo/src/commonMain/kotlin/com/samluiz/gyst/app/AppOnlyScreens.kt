package com.samluiz.gyst.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.demo.demoStrings
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.openfinance.OpenFinanceErrorCode
import com.samluiz.gyst.domain.openfinance.OpenFinanceSyncService
import com.samluiz.gyst.domain.service.AdvisorActionProposal
import com.samluiz.gyst.domain.service.AdvisorAttachment
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickResult
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionService
import com.samluiz.gyst.domain.service.ImageImportService
import com.samluiz.gyst.domain.service.StatementImportService
import com.samluiz.gyst.presentation.MainState

// Replacements for the screens that need an account, a credential or device access. `webDemo/build.gradle.kts`
// leaves the originals out, which also keeps their code out of the download. Signatures must match the originals.

@Composable
private fun AppOnlyScreen(
    s: AppStrings,
    onBack: (() -> Unit)? = null,
) {
    val strings = demoStrings(s.languageCode)
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PanelCard(title = strings.appOnlyTitle, icon = Icons.Default.PhoneAndroid) {
            Text(
                text = strings.appOnlyMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (onBack != null) CompactPrimaryButton(text = strings.back, onClick = onBack)
        }
    }
}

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
) = AppOnlyScreen(s, onBack)

@Composable
internal fun ImageImportRoute(
    s: AppStrings,
    service: ImageImportService,
    categories: List<Category>,
    onBack: () -> Unit,
    onConfigureProvider: () -> Unit,
    onImportCompleted: () -> Unit,
) = AppOnlyScreen(s, onBack)

@Composable
internal fun StatementImportRoute(
    s: AppStrings,
    service: StatementImportService,
    categories: List<Category>,
    creditCards: List<CreditCard>,
    onBack: () -> Unit,
    onImportCompleted: () -> Unit,
) = AppOnlyScreen(s, onBack)

@Composable
internal fun AutomaticDetectionSettingsRoute(
    s: AppStrings,
    service: AutomaticTransactionDetectionService,
    onBack: () -> Unit,
    onOpenPending: () -> Unit,
) = AppOnlyScreen(s, onBack)

@Composable
internal fun PendingTransactionSuggestionsRoute(
    s: AppStrings,
    service: AutomaticTransactionDetectionService,
    onBack: () -> Unit,
    onReview: (String) -> Unit,
    onOpenSettings: () -> Unit,
) = AppOnlyScreen(s, onBack)

@Composable
internal fun TransactionSuggestionReviewRoute(
    suggestionId: String,
    s: AppStrings,
    service: AutomaticTransactionDetectionService,
    categories: List<Category>,
    onBack: () -> Unit,
    onOpenPending: () -> Unit,
    onApproved: () -> Unit = {},
) = AppOnlyScreen(s, onBack)

@Composable
internal fun AdvisorPlanningContent(
    s: AppStrings,
    state: MainState,
    onConfigure: (AdvisorConfig, String?) -> Unit,
    onAsk: (String, String) -> Unit,
    onEnsureOverview: (Boolean, String) -> Unit,
    onCreateConversation: (String?) -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (String, String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onRetryMessage: (String, String) -> Unit,
    onCancelResponse: () -> Unit,
    onDisconnect: () -> Unit,
    onSwitchProfile: (String) -> Unit = {},
    onApplyAction: (AdvisorActionProposal) -> Unit = {},
    onFetchModels: (String, String?, String, String?) -> Unit = { _, _, _, _ -> },
    onAskWithAttachments: ((String, String, List<AdvisorAttachment>) -> Unit)? = null,
    canAttachFiles: Boolean = false,
    onPickAttachment: (suspend () -> AdvisorAttachmentPickResult)? = null,
    autoPromptConfig: Boolean = true,
) = AppOnlyScreen(s)

/** The demo never syncs, so no sync error can surface. */
internal fun openFinanceErrorLabel(
    of: OpenFinanceStrings,
    code: OpenFinanceErrorCode?,
): String? = null

internal fun paymentMethodLabel(
    payment: String?,
    s: AppStrings,
): String =
    when (PaymentMethod.entries.firstOrNull { it.name.equals(payment?.trim(), ignoreCase = true) }) {
        PaymentMethod.PIX -> s.imageImportPaymentPix
        PaymentMethod.DEBIT -> s.imageImportPaymentDebit
        PaymentMethod.CREDIT -> s.ledger.paymentCredit
        PaymentMethod.CASH -> s.imageImportPaymentCash
        PaymentMethod.TRANSFER -> s.imageImportPaymentTransfer
        null -> s.imageImportPaymentUnknown
    }
