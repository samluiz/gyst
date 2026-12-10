package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CreditCard
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.IncomeEntry
import com.samluiz.gyst.domain.model.InstallmentPlan
import com.samluiz.gyst.domain.model.PaymentMethod
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.openfinance.BrazilianBankBrand
import com.samluiz.gyst.domain.openfinance.MerchantCleaner
import com.samluiz.gyst.domain.openfinance.OpenFinanceEntityMetadata

private data class DetailRowEntry(
    val label: String,
    val value: String,
    val valueColor: Color? = null,
)

@Composable
internal fun ExpenseDetailDialog(
    s: AppStrings,
    expense: Expense,
    category: Category?,
    categories: List<Category>,
    card: CreditCard?,
    metadata: OpenFinanceEntityMetadata?,
    isOpenFinanceMode: Boolean,
    isTrackedAsFixed: Boolean = false,
    onToggleFixedRecurring: (() -> Unit)? = null,
    onQuickChangeCategory: (String) -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onIgnore: (() -> Unit)?,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val d = s.v32
    val rawFallback = expense.displayDescription().orEmpty()
    val cleanTitle =
        MerchantCleaner.cleanDisplayTitle(
            rawDescription = metadata?.descriptionRaw ?: rawFallback,
            merchantName = metadata?.merchantName,
            counterpartyName = metadata?.counterpartyName,
            merchantBusinessName = metadata?.merchantBusinessName,
        ).ifBlank { rawFallback.ifBlank { s.noDescription } }

    val cardLastDigits = metadata?.cardLastDigits?.takeIf(String::isNotBlank)
    val cardDisplay =
        when {
            card != null && cardLastDigits != null -> "${card.name} •••• $cardLastDigits"
            card != null -> card.name
            cardLastDigits != null -> "•••• $cardLastDigits"
            else -> null
        }

    val rows =
        buildTransactionDetailRows(
            s = s,
            metadata = metadata,
            cardDisplay = cardDisplay,
        )
    val isTransferLike =
        expense.paymentMethod == PaymentMethod.PIX ||
            expense.paymentMethod == PaymentMethod.TRANSFER ||
            metadata?.operationType.equals("PIX", ignoreCase = true)

    AppDialog(
        title = d.expenseDetailTitle,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 460.dp,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailHeroHeader(
                title = cleanTitle,
                amountText = formatBrl(expense.amountCents),
                amountColor = MaterialTheme.colorScheme.onSurface,
                institutionName = metadata?.institutionName,
                pills =
                    listOfNotNull(
                        buildString {
                            append(formatLocalDateShort(expense.occurredAt, s.languageCode, includeYear = true))
                            formatTransactionTimeShort(metadata?.transactionDateTime)?.let { append(" • $it") }
                        },
                        paymentMethodLabel(expense.paymentMethod, s),
                        card?.takeIf { expense.paymentMethod == PaymentMethod.CREDIT }?.name,
                        category?.name,
                    ),
            )

            if (categories.isNotEmpty()) {
                QuickCategoryRow(
                    label = d.quickChangeCategory,
                    categories = categories,
                    selectedCategoryId = expense.categoryId,
                    onSelect = onQuickChangeCategory,
                )
            }

            if (onToggleFixedRecurring != null) {
                CompactPrimaryButton(
                    text = if (isTrackedAsFixed) d.fixedRecurringActive else d.markAsFixedRecurring,
                    compact = true,
                    squared = true,
                    subtle = !isTrackedAsFixed,
                    leadingContent = {
                        Icon(
                            imageVector = if (isTrackedAsFixed) Icons.Default.Check else Icons.Default.Repeat,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onToggleFixedRecurring,
                )
            }

            OpenFinanceMetadataBlock(
                s = s,
                rows = rows,
                descriptionRaw = metadata?.descriptionRaw?.takeIf { !it.equals(cleanTitle, ignoreCase = true) },
                showEmptyHint = isOpenFinanceMode && metadata == null,
            )
        }

        HairlineDivider()
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompactPrimaryButton(
                text = s.edit,
                compact = true,
                squared = true,
                subtle = true,
                onClick = {
                    onDismiss()
                    onEdit()
                },
            )
            CompactPrimaryButton(
                text = s.duplicate,
                compact = true,
                squared = true,
                subtle = true,
                onClick = {
                    onDismiss()
                    onDuplicate()
                },
            )
            if (onIgnore != null) {
                CompactPrimaryButton(
                    text = if (isTransferLike) d.markInternalTransfer else s.v3.ignoreTransaction,
                    compact = true,
                    squared = true,
                    subtle = true,
                    onClick = {
                        onDismiss()
                        onIgnore()
                    },
                )
            }
            CompactPrimaryButton(
                text = s.delete,
                compact = true,
                squared = true,
                danger = true,
                onClick = {
                    onDismiss()
                    onDelete()
                },
            )
        }
    }
}

@Composable
internal fun IncomeDetailDialog(
    s: AppStrings,
    income: IncomeEntry,
    metadata: OpenFinanceEntityMetadata?,
    isOpenFinanceMode: Boolean,
    onEdit: () -> Unit,
    onIgnore: (() -> Unit)? = null,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val d = s.v32
    val cleanTitle =
        MerchantCleaner.cleanDisplayTitle(
            rawDescription = metadata?.descriptionRaw ?: income.description,
            merchantName = metadata?.merchantName,
            counterpartyName = metadata?.counterpartyName,
            merchantBusinessName = metadata?.merchantBusinessName,
        ).ifBlank { income.description }

    val rows = buildTransactionDetailRows(s = s, metadata = metadata, cardDisplay = null)

    AppDialog(
        title = d.incomeDetailTitle,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 460.dp,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailHeroHeader(
                title = cleanTitle,
                amountText = "+ ${formatBrl(income.amountCents)}",
                amountColor = gystPositiveColor(),
                institutionName = metadata?.institutionName,
                pills =
                    listOf(
                        buildString {
                            append(formatLocalDateShort(income.receivedAt, s.languageCode, includeYear = true))
                            formatTransactionTimeShort(metadata?.transactionDateTime)?.let { append(" • $it") }
                        },
                        incomeKindLabel(income.kind, s),
                    ),
            )

            OpenFinanceMetadataBlock(
                s = s,
                rows = rows,
                descriptionRaw = metadata?.descriptionRaw?.takeIf { !it.equals(cleanTitle, ignoreCase = true) },
                showEmptyHint = isOpenFinanceMode && metadata == null,
            )
        }

        HairlineDivider()
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompactPrimaryButton(
                text = s.edit,
                compact = true,
                squared = true,
                subtle = true,
                onClick = {
                    onDismiss()
                    onEdit()
                },
            )
            if (onIgnore != null) {
                CompactPrimaryButton(
                    text = d.markInternalTransfer,
                    compact = true,
                    squared = true,
                    subtle = true,
                    onClick = {
                        onDismiss()
                        onIgnore()
                    },
                )
            }
            CompactPrimaryButton(
                text = s.delete,
                compact = true,
                squared = true,
                danger = true,
                onClick = {
                    onDismiss()
                    onDelete()
                },
            )
        }
    }
}

@Composable
internal fun InstallmentDetailDialog(
    s: AppStrings,
    plan: InstallmentPlan,
    category: Category?,
    currentMonth: YearMonth,
    metadata: OpenFinanceEntityMetadata?,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val d = s.v32
    val totalMonths =
        ((plan.endYearMonth.year - plan.startYearMonth.year) * 12 + (plan.endYearMonth.month - plan.startYearMonth.month) + 1)
            .coerceAtLeast(1)
    val elapsedMonths =
        ((currentMonth.year - plan.startYearMonth.year) * 12 + (currentMonth.month - plan.startYearMonth.month) + 1)
            .coerceIn(1, totalMonths)
    val remainingMonths = (totalMonths - elapsedMonths).coerceAtLeast(0)
    val progress = (elapsedMonths.toFloat() / totalMonths.toFloat()).coerceIn(0f, 1f)
    val totalCommitmentCents = plan.monthlyAmountCents * totalMonths
    val rangeLabel =
        "${formatYearMonthHuman(plan.startYearMonth, s.languageCode)} → " +
            formatYearMonthHuman(plan.endYearMonth, s.languageCode)

    val baseRows =
        listOf(
            DetailRowEntry(d.detailMonthlyCharge, formatBrl(plan.monthlyAmountCents)),
            DetailRowEntry(d.detailTotalPurchase, formatBrl(metadata?.totalPurchaseCents ?: totalCommitmentCents)),
            DetailRowEntry(d.detailProgress, "$elapsedMonths/$totalMonths ($rangeLabel)"),
        )
    val ofRows =
        buildTransactionDetailRows(
            s = s,
            metadata = metadata,
            cardDisplay = metadata?.cardLastDigits?.let { "•••• $it" },
            includeInstallmentFields = false,
        )

    AppDialog(
        title = d.installmentDetailTitle,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 460.dp,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailHeroHeader(
                title = plan.name,
                amountText = formatBrl(plan.monthlyAmountCents),
                amountColor = MaterialTheme.colorScheme.onSurface,
                institutionName = metadata?.institutionName,
                pills =
                    listOfNotNull(
                        "$elapsedMonths/$totalMonths",
                        d.detailRemainingMonths.replace("{count}", remainingMonths.toString()),
                        category?.name,
                    ),
            )

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = MaterialTheme.colorScheme.primary,
            )

            DetailKeyValueList(rows = baseRows)

            if (ofRows.isNotEmpty() || !metadata?.descriptionRaw.isNullOrBlank()) {
                OpenFinanceMetadataBlock(
                    s = s,
                    rows = ofRows,
                    descriptionRaw = metadata?.descriptionRaw?.takeIf { !it.equals(plan.name, ignoreCase = true) },
                    showEmptyHint = false,
                )
            }
        }

        HairlineDivider()
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompactPrimaryButton(
                text = s.edit,
                compact = true,
                squared = true,
                subtle = true,
                onClick = {
                    onDismiss()
                    onEdit()
                },
            )
            CompactPrimaryButton(
                text = s.duplicate,
                compact = true,
                squared = true,
                subtle = true,
                onClick = {
                    onDismiss()
                    onDuplicate()
                },
            )
            CompactPrimaryButton(
                text = s.delete,
                compact = true,
                squared = true,
                danger = true,
                onClick = {
                    onDismiss()
                    onDelete()
                },
            )
        }
    }
}

@Composable
internal fun ReserveDetailDialog(
    s: AppStrings,
    reserve: SavingsReserve,
    linkedGoalName: String?,
    metadata: OpenFinanceEntityMetadata?,
    onLinkGoal: () -> Unit,
    onHideSynced: (() -> Unit)? = null,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val d = s.v32
    val g = s.v31
    val isSynced = reserve.source != ReserveSource.MANUAL
    val positiveColor = gystPositiveColor()
    val negativeColor = LocalGystPalette.current.negative

    val rows =
        buildList {
            val bank = metadata?.institutionName ?: reserve.institutionName
            if (!bank.isNullOrBlank()) add(DetailRowEntry(d.detailBank, bank))
            metadata?.accountName?.takeIf(String::isNotBlank)?.let { add(DetailRowEntry(d.detailAccount, it)) }
            metadata?.operationType?.takeIf(String::isNotBlank)?.let { add(DetailRowEntry(d.detailType, it)) }
            metadata?.investmentCode?.takeIf(String::isNotBlank)?.let { add(DetailRowEntry(d.detailInvestmentCode, it)) }
            metadata?.investmentIsin?.takeIf(String::isNotBlank)?.let { add(DetailRowEntry(d.detailInvestmentIsin, it)) }
            metadata?.investmentIssuer?.takeIf(String::isNotBlank)?.let { add(DetailRowEntry(d.detailInvestmentIssuer, it)) }
            metadata?.investmentRate?.takeIf(String::isNotBlank)?.let { add(DetailRowEntry(d.detailInvestmentRate, it, positiveColor)) }
            metadata?.investmentGrossCents?.let { gross ->
                add(DetailRowEntry(d.detailInvestmentGross, formatBrl(gross)))
            }
            metadata?.investmentProfitCents?.let { profit ->
                add(
                    DetailRowEntry(
                        label = d.detailInvestmentProfit,
                        value = formatSigned(profit),
                        valueColor = if (profit >= 0L) positiveColor else negativeColor,
                    ),
                )
            }
            metadata?.investmentTaxesCents?.takeIf { it > 0L }?.let { taxes ->
                add(DetailRowEntry(d.detailInvestmentTaxes, formatBrl(taxes)))
            }
            metadata?.investmentDueDate?.let { due ->
                add(DetailRowEntry(d.detailInvestmentDueDate, formatLocalDateShort(due, s.languageCode, includeYear = true)))
            }
            add(DetailRowEntry(d.detailLinkedGoal, linkedGoalName ?: g.noLinkedGoal))
            if (!reserve.note.isNullOrBlank()) add(DetailRowEntry(d.detailNote, reserve.note))
        }

    AppDialog(
        title = d.reserveDetailTitle,
        onClose = onDismiss,
        closeLabel = s.close,
        maxWidth = 460.dp,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailHeroHeader(
                title = reserve.name,
                amountText = formatBrl(reserve.balanceCents),
                amountColor = positiveColor,
                institutionName = metadata?.institutionName ?: reserve.institutionName,
                pills =
                    listOfNotNull(
                        reserveKindLabel(reserve.kind, s),
                        if (isSynced) g.reserveSourceSynced else g.reserveSourceManual,
                        linkedGoalName,
                    ),
            )

            DetailKeyValueList(rows = rows)

            if (isSynced && metadata == null) {
                Text(
                    text = d.detailNoMetadataHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        HairlineDivider()
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompactPrimaryButton(
                text = g.linkedGoalLabel,
                compact = true,
                squared = true,
                onClick = {
                    onDismiss()
                    onLinkGoal()
                },
            )
            if (isSynced && onHideSynced != null) {
                CompactPrimaryButton(
                    text = d.hideSyncedReserve,
                    compact = true,
                    squared = true,
                    danger = true,
                    onClick = {
                        onDismiss()
                        onHideSynced()
                    },
                )
            }
            if (!isSynced) {
                CompactPrimaryButton(
                    text = s.edit,
                    compact = true,
                    squared = true,
                    subtle = true,
                    onClick = {
                        onDismiss()
                        onEdit()
                    },
                )
                CompactPrimaryButton(
                    text = s.delete,
                    compact = true,
                    squared = true,
                    danger = true,
                    onClick = {
                        onDismiss()
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun DetailHeroHeader(
    title: String,
    amountText: String,
    amountColor: Color,
    institutionName: String?,
    pills: List<String>,
) {
    val bankAppLauncher = rememberBankAppLauncher()
    val bankBrand =
        remember(institutionName) {
            institutionName?.takeIf(String::isNotBlank)?.let {
                BrazilianBankBrand.resolveFromHints(listOf(it))
            }
        }
    val canOpenBankApp =
        remember(bankBrand, bankAppLauncher) {
            bankBrand != null && bankAppLauncher.canLaunch(bankBrand.androidPackageNames)
        }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!institutionName.isNullOrBlank()) {
                BankBrandBadge(brandId = null, institutionName = institutionName, size = 32.dp)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = amountText,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = amountColor,
                )
            }
            if (canOpenBankApp && bankBrand != null) {
                IconCompactButton(
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = bankBrand.displayName,
                    compact = true,
                    subtle = true,
                    onClick = { bankAppLauncher.launch(bankBrand.androidPackageNames) },
                )
            }
        }
        if (pills.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pills.forEach { pill ->
                    StatusPill(
                        label = pill,
                        accentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        showDot = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickCategoryRow(
    label: String,
    categories: List<Category>,
    selectedCategoryId: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            categories.forEach { cat ->
                AppToggleChip(
                    selected = cat.id == selectedCategoryId,
                    onClick = { onSelect(cat.id) },
                    text = cat.name,
                )
            }
        }
    }
}

@Composable
private fun OpenFinanceMetadataBlock(
    s: AppStrings,
    rows: List<DetailRowEntry>,
    descriptionRaw: String?,
    showEmptyHint: Boolean,
) {
    val d = s.v32
    val palette = LocalGystPalette.current
    if (rows.isEmpty() && descriptionRaw.isNullOrBlank() && !showEmptyHint) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = d.openFinanceDetailsSection.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (rows.isNotEmpty()) {
            DetailKeyValueList(rows = rows)
        }
        if (!descriptionRaw.isNullOrBlank()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surfaceSubtle)
                        .border(1.dp, palette.hairline, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = d.detailOriginalDescription,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = descriptionRaw,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (showEmptyHint && rows.isEmpty()) {
            Text(
                text = d.detailNoMetadataHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DetailKeyValueList(rows: List<DetailRowEntry>) {
    val palette = LocalGystPalette.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(palette.surfaceSubtle)
                .border(1.dp, palette.hairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        rows.forEachIndexed { idx, row ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = row.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(0.44f),
                )
                Text(
                    text = row.value,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = row.valueColor ?: MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(0.56f),
                )
            }
            if (idx < rows.lastIndex) {
                HairlineDivider(color = palette.hairline.copy(alpha = 0.65f))
            }
        }
    }
}

private fun buildTransactionDetailRows(
    s: AppStrings,
    metadata: OpenFinanceEntityMetadata?,
    cardDisplay: String?,
    includeInstallmentFields: Boolean = true,
): List<DetailRowEntry> {
    if (metadata == null && cardDisplay == null) return emptyList()
    val d = s.v32
    return buildList {
        metadata?.institutionName?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailBank, it))
        }
        val accountLabel =
            listOfNotNull(
                metadata?.accountName?.takeIf(String::isNotBlank),
                metadata?.accountNumber?.takeIf(String::isNotBlank)?.let { "• $it" },
            ).joinToString(" ")
        if (accountLabel.isNotBlank()) add(DetailRowEntry(d.detailAccount, accountLabel))
        metadata?.operationType?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailOperation, it))
        }
        cardDisplay?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailCard, it))
        }
        metadata?.merchantName?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailMerchant, it))
        }
        metadata?.merchantBusinessName
            ?.takeIf { it.isNotBlank() && !it.equals(metadata.merchantName, ignoreCase = true) }
            ?.let { add(DetailRowEntry(d.detailBusinessName, it)) }
        metadata?.merchantCnpj?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailCnpj, formatBrazilianDocument(it)))
        }
        metadata?.merchantCnae?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailCnae, it))
        }
        metadata?.counterpartyName?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailCounterparty, it))
        }
        metadata?.counterpartyDocument?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailDocument, formatBrazilianDocument(it)))
        }
        metadata?.counterpartyBank?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailCounterpartyBank, BrazilianBankBrand.formatCompeRoutingInfo(it)))
        }
        if (includeInstallmentFields && metadata?.installmentNumber != null && metadata.totalInstallments != null) {
            add(DetailRowEntry(d.detailInstallment, "${metadata.installmentNumber}/${metadata.totalInstallments}"))
        }
        if (includeInstallmentFields && metadata?.totalPurchaseCents != null) {
            add(DetailRowEntry(d.detailTotalPurchase, formatBrl(metadata.totalPurchaseCents)))
        }
        metadata?.purchaseDate?.let { purchaseDate ->
            add(DetailRowEntry(d.detailPurchaseDate, formatLocalDateShort(purchaseDate, s.languageCode, includeYear = true)))
        }
        metadata?.providerCategory?.takeIf(String::isNotBlank)?.let {
            add(DetailRowEntry(d.detailProviderCategory, it))
        }
    }
}

internal fun formatBrazilianDocument(raw: String): String {
    val digits = raw.filter(Char::isDigit)
    return when {
        digits.length == 14 && raw.all { it.isDigit() || it in setOf('.', '/', '-') } ->
            "${digits.substring(0, 2)}.${digits.substring(2, 5)}.${digits.substring(5, 8)}/" +
                "${digits.substring(8, 12)}-${digits.substring(12, 14)}"
        digits.length == 11 && raw.all { it.isDigit() || it in setOf('.', '-') } ->
            "${digits.substring(0, 3)}.${digits.substring(3, 6)}.${digits.substring(6, 9)}-${digits.substring(9, 11)}"
        else -> raw
    }
}
