package com.samluiz.gyst.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.openfinance.LedgerMode
import gyst.shared.generated.resources.OpenspaceRegular
import gyst.shared.generated.resources.Res
import org.jetbrains.compose.resources.Font

private const val ONBOARDING_TOTAL_STEPS = 4
private const val URL_MEU_PLUGGY = "https://meu.pluggy.ai"
private const val URL_DASHBOARD_PLUGGY = "https://dashboard.pluggy.ai"

@Composable
internal fun OnboardingScreen(
    s: AppStrings,
    currentMonth: YearMonth,
    initialCycleConfig: FinancialCycleConfig,
    initialLedgerMode: LedgerMode,
    onSkip: () -> Unit,
    onComplete: (BudgetCycleMode, Int, LedgerMode, Boolean) -> Unit,
    initialStep: Int = 0,
) {
    val o = s.v38
    var step by remember(initialStep) { mutableIntStateOf(initialStep.coerceIn(0, ONBOARDING_TOTAL_STEPS - 1)) }
    var selectedMode by remember(initialCycleConfig.mode) { mutableStateOf(initialCycleConfig.mode) }
    var customDayText by remember(initialCycleConfig.customDay) {
        mutableStateOf(initialCycleConfig.customDay.coerceIn(1, 31).toString())
    }
    var selectedLedgerMode by remember(initialLedgerMode) { mutableStateOf(LedgerMode.OPEN_FINANCE) }
    var showPluggyGuide by remember { mutableStateOf(false) }

    val effectiveDay = customDayText.toIntOrNull()?.coerceIn(1, 31) ?: initialCycleConfig.customDay
    val draftCycleConfig = FinancialCycleConfig(mode = selectedMode, customDay = effectiveDay)
    val palette = LocalGystPalette.current

    Box(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .widthIn(max = 520.dp)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OnboardingHeaderBar(
                step = step,
                totalSteps = ONBOARDING_TOTAL_STEPS,
                stepCounterTemplate = o.onboardingStepCounter,
                skipLabel = o.onboardingSkip,
                onSkip = onSkip,
            )

            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AnimatedContent(targetState = step, label = "onboarding-step") { currentStep ->
                    when (currentStep) {
                        0 -> OnboardingWelcomeStep(s = s)
                        1 ->
                            OnboardingCycleStep(
                                s = s,
                                currentMonth = currentMonth,
                                draftConfig = draftCycleConfig,
                                customDayText = customDayText,
                                onSelectMode = { selectedMode = it },
                                onCustomDayChange = { customDayText = it.filter(Char::isDigit).take(2) },
                            )
                        2 ->
                            OnboardingModeStep(
                                s = s,
                                selectedLedgerMode = selectedLedgerMode,
                                onSelectLedgerMode = { selectedLedgerMode = it },
                                onOpenPluggyGuide = { showPluggyGuide = true },
                            )
                        else ->
                            OnboardingReadyStep(
                                s = s,
                                currentMonth = currentMonth,
                                draftConfig = draftCycleConfig,
                                selectedLedgerMode = selectedLedgerMode,
                            )
                    }
                }
            }

            HorizontalDivider(color = palette.hairline)

            OnboardingFooterBar(
                s = s,
                step = step,
                selectedLedgerMode = selectedLedgerMode,
                isCycleValid = selectedMode != BudgetCycleMode.CUSTOM_DAY || (customDayText.toIntOrNull() ?: 0) in 1..31,
                onBack = { if (step > 0) step-- },
                onNext = { if (step < ONBOARDING_TOTAL_STEPS - 1) step++ },
                onComplete = { openPluggyAfter ->
                    onComplete(selectedMode, effectiveDay, selectedLedgerMode, openPluggyAfter)
                },
            )
        }
    }

    if (showPluggyGuide) {
        PluggyConnectionGuideDialog(
            s = s,
            onClose = { showPluggyGuide = false },
            onReadyToConnect = {
                showPluggyGuide = false
                selectedLedgerMode = LedgerMode.OPEN_FINANCE
                if (step < ONBOARDING_TOTAL_STEPS - 1) step = ONBOARDING_TOTAL_STEPS - 1
            },
        )
    }
}

@Composable
private fun OnboardingHeaderBar(
    step: Int,
    totalSteps: Int,
    stepCounterTemplate: String,
    skipLabel: String,
    onSkip: () -> Unit,
) {
    val palette = LocalGystPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text =
                    stepCounterTemplate
                        .replace("{step}", (step + 1).toString())
                        .replace("{total}", totalSteps.toString()),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onSkip) {
                Text(skipLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(totalSteps) { index ->
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (index <= step) MaterialTheme.colorScheme.primary else palette.hairline,
                            ),
                )
            }
        }
    }
}

@Composable
private fun OnboardingWelcomeStep(s: AppStrings) {
    val o = s.v38
    val logoFont = FontFamily(Font(Res.font.OpenspaceRegular))
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Gyst",
            style = MaterialTheme.typography.displaySmall.copy(fontFamily = logoFont, fontWeight = FontWeight.Normal),
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = o.onboardingWelcomeTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = o.onboardingWelcomeSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(4.dp))
        OnboardingPillarCard(
            icon = Icons.Default.CalendarMonth,
            title = o.onboardingPillarCycleTitle,
            body = o.onboardingPillarCycleBody,
        )
        OnboardingPillarCard(
            icon = Icons.Default.AccountBalance,
            title = o.onboardingPillarOpenFinanceTitle,
            body = o.onboardingPillarOpenFinanceBody,
        )
        OnboardingPillarCard(
            icon = Icons.Default.AutoAwesome,
            title = o.onboardingPillarForecastTitle,
            body = o.onboardingPillarForecastBody,
        )
    }
}

@Composable
private fun OnboardingPillarCard(
    icon: ImageVector,
    title: String,
    body: String,
) {
    val palette = LocalGystPalette.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, palette.hairline),
        shape = RoundedCornerShape(10.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OnboardingCycleStep(
    s: AppStrings,
    currentMonth: YearMonth,
    draftConfig: FinancialCycleConfig,
    customDayText: String,
    onSelectMode: (BudgetCycleMode) -> Unit,
    onCustomDayChange: (String) -> Unit,
) {
    val o = s.v38
    val c = s.v31
    val (cycleStart, cycleEnd) = remember(currentMonth, draftConfig) { FinancialCycle.bounds(currentMonth, draftConfig) }
    val crossYear = cycleStart.year != cycleEnd.year
    val rangePreview =
        "${formatLocalDateShort(cycleStart, s.languageCode, includeYear = crossYear)} – " +
            formatLocalDateShort(cycleEnd, s.languageCode, includeYear = crossYear)
    val parsedDay = customDayText.toIntOrNull()
    val isValidDay = parsedDay != null && parsedDay in 1..31

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = o.onboardingCycleTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = o.onboardingCycleSubtitle,
            style = MaterialTheme.typography.bodyMedium,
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
            onboardingCyclePresets(s).forEach { (mode, label) ->
                AppToggleChip(
                    selected = draftConfig.mode == mode,
                    onClick = { onSelectMode(mode) },
                    text = label,
                )
            }
        }
        AnimatedVisibility(visible = draftConfig.mode == BudgetCycleMode.CUSTOM_DAY) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CompactInput(
                    value = customDayText,
                    onValueChange = onCustomDayChange,
                    label = c.cycleCustomDayLabel,
                    isError = customDayText.isNotBlank() && !isValidDay,
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                    supportingText = if (customDayText.isNotBlank() && !isValidDay) c.cycleCustomDayRangeError else null,
                )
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
private fun OnboardingModeStep(
    s: AppStrings,
    selectedLedgerMode: LedgerMode,
    onSelectLedgerMode: (LedgerMode) -> Unit,
    onOpenPluggyGuide: () -> Unit,
) {
    val o = s.v38
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = o.onboardingModeTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = o.onboardingModeSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OnboardingChoiceCard(
            selected = selectedLedgerMode == LedgerMode.OPEN_FINANCE,
            icon = Icons.Default.AccountBalance,
            title = o.onboardingModeOpenFinanceTitle,
            badge = o.onboardingModeOpenFinanceBadge,
            body = o.onboardingModeOpenFinanceBody,
            onClick = { onSelectLedgerMode(LedgerMode.OPEN_FINANCE) },
            footer = {
                CompactPrimaryButton(
                    text = o.pluggyGuideButton,
                    compact = true,
                    subtle = true,
                    squared = true,
                    onClick = onOpenPluggyGuide,
                )
            },
        )
        OnboardingChoiceCard(
            selected = selectedLedgerMode == LedgerMode.MANUAL,
            icon = Icons.Default.EditNote,
            title = o.onboardingModeManualTitle,
            badge = null,
            body = o.onboardingModeManualBody,
            onClick = { onSelectLedgerMode(LedgerMode.MANUAL) },
        )
    }
}

@Composable
private fun OnboardingChoiceCard(
    selected: Boolean,
    icon: ImageVector,
    title: String,
    badge: String?,
    body: String,
    onClick: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
) {
    val palette = LocalGystPalette.current
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else palette.hairline
    val bgColor =
        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        shape = RoundedCornerShape(10.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                badge?.let {
                    StatusPill(label = it, accentColor = MaterialTheme.colorScheme.primary, showDot = false)
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            footer?.invoke()
        }
    }
}

@Composable
private fun OnboardingReadyStep(
    s: AppStrings,
    currentMonth: YearMonth,
    draftConfig: FinancialCycleConfig,
    selectedLedgerMode: LedgerMode,
) {
    val o = s.v38
    val palette = LocalGystPalette.current
    val cycleLabel = onboardingCycleLabel(draftConfig, s)
    val (cycleStart, cycleEnd) = remember(currentMonth, draftConfig) { FinancialCycle.bounds(currentMonth, draftConfig) }
    val rangePreview =
        "${formatLocalDateShort(cycleStart, s.languageCode)} – ${formatLocalDateShort(cycleEnd, s.languageCode)}"
    val modeLabel =
        if (selectedLedgerMode == LedgerMode.OPEN_FINANCE) o.onboardingModeOpenFinanceTitle else o.onboardingModeManualTitle

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = palette.positive,
            modifier = Modifier.size(34.dp),
        )
        Text(
            text = o.onboardingReadyTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = o.onboardingReadySubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PanelCard(title = "", borderColor = palette.hairline) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = o.onboardingReadyCycleLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "$cycleLabel ($rangePreview)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            HorizontalDivider(color = palette.hairline)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = o.onboardingReadyModeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = modeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Text(
            text = o.onboardingReadyTip,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OnboardingFooterBar(
    s: AppStrings,
    step: Int,
    selectedLedgerMode: LedgerMode,
    isCycleValid: Boolean,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onComplete: (Boolean) -> Unit,
) {
    val o = s.v38
    val isLast = step == ONBOARDING_TOTAL_STEPS - 1
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isLast && selectedLedgerMode == LedgerMode.OPEN_FINANCE) {
            CompactPrimaryButton(
                text = o.onboardingCtaConnectPluggy,
                squared = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onComplete(true) },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactPrimaryButton(
                    text = o.onboardingBack,
                    compact = true,
                    subtle = true,
                    squared = true,
                    onClick = onBack,
                )
                CompactPrimaryButton(
                    text = o.onboardingCtaStartApp,
                    compact = true,
                    subtle = true,
                    squared = true,
                    modifier = Modifier.weight(1f),
                    onClick = { onComplete(false) },
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    CompactPrimaryButton(
                        text = o.onboardingBack,
                        compact = true,
                        subtle = true,
                        squared = true,
                        onClick = onBack,
                    )
                }
                CompactPrimaryButton(
                    text = if (isLast) o.onboardingCtaStartApp else o.onboardingNext,
                    enabled = step != 1 || isCycleValid,
                    squared = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (isLast) onComplete(false) else onNext()
                    },
                )
            }
        }
    }
}

@Composable
internal fun PluggyConnectionGuideDialog(
    s: AppStrings,
    onClose: () -> Unit,
    onReadyToConnect: () -> Unit = onClose,
) {
    val g = s.v38
    val uriHandler = LocalUriHandler.current
    val palette = LocalGystPalette.current

    AppDialog(
        title = g.pluggyGuideTitle,
        onClose = onClose,
        closeLabel = s.close,
        onDismissRequest = onClose,
        maxWidth = 520.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusPill(
                label = g.pluggyGuideFreeBadge,
                accentColor = palette.positive,
                showDot = false,
            )
            Text(
                text = g.pluggyGuideSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            PluggyGuideStepCard(
                stepNumber = 1,
                title = g.pluggyGuideStep1Title,
                body = g.pluggyGuideStep1Body,
                tip = null,
                actionLabel = g.pluggyGuideStep1Action,
                onAction = { runCatching { uriHandler.openUri(URL_MEU_PLUGGY) } },
            )
            PluggyGuideStepCard(
                stepNumber = 2,
                title = g.pluggyGuideStep2Title,
                body = g.pluggyGuideStep2Body,
                tip = g.pluggyGuideStep2Tip,
                actionLabel = g.pluggyGuideStep2Action,
                onAction = { runCatching { uriHandler.openUri(URL_DASHBOARD_PLUGGY) } },
            )
            PluggyGuideStepCard(
                stepNumber = 3,
                title = g.pluggyGuideStep3Title,
                body = g.pluggyGuideStep3Body,
                tip = g.pluggyGuideStep3Tip,
                actionLabel = null,
                onAction = null,
            )
            PluggyGuideStepCard(
                stepNumber = 4,
                title = g.pluggyGuideStep4Title,
                body = g.pluggyGuideStep4Body,
                tip = g.pluggyGuideStep4Tip,
                actionLabel = null,
                onAction = null,
            )

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surfaceSubtle)
                        .border(1.dp, palette.hairline, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = palette.positive,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = g.pluggyGuideSecurityNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        HairlineDivider()

        CompactPrimaryButton(
            text = g.pluggyGuideFinishCta,
            squared = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onReadyToConnect,
        )
    }
}

@Composable
private fun PluggyGuideStepCard(
    stepNumber: Int,
    title: String,
    body: String,
    tip: String?,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    val palette = LocalGystPalette.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(palette.surfaceSubtle)
                .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stepNumber.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = title.removePrefix("$stepNumber. "),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        tip?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (actionLabel != null && onAction != null) {
            Row(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onAction)
                        .padding(vertical = 3.dp, horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
}

private fun onboardingCyclePresets(s: AppStrings): List<Pair<BudgetCycleMode, String>> {
    val c = s.v31
    return listOf(
        BudgetCycleMode.CALENDAR_MONTH to c.cycleCalendarMonth,
        BudgetCycleMode.PENULTIMATE_BUSINESS_DAY to c.cyclePenultimateBusinessDay,
        BudgetCycleMode.LAST_BUSINESS_DAY to c.cycleLastBusinessDay,
        BudgetCycleMode.FIFTH_BUSINESS_DAY to c.cycleFifthBusinessDay,
        BudgetCycleMode.DAY_25_BUSINESS to c.cycleDay25,
        BudgetCycleMode.DAY_15_BUSINESS to c.cycleDay15,
        BudgetCycleMode.CUSTOM_DAY to c.cycleCustomDay,
    )
}

internal fun onboardingCycleLabel(
    config: FinancialCycleConfig,
    s: AppStrings,
): String {
    val c = s.v31
    return when (config.mode) {
        BudgetCycleMode.CALENDAR_MONTH -> c.cycleCalendarMonth
        BudgetCycleMode.PENULTIMATE_BUSINESS_DAY -> c.cyclePenultimateBusinessDay
        BudgetCycleMode.LAST_BUSINESS_DAY -> c.cycleLastBusinessDay
        BudgetCycleMode.LAST_CALENDAR_DAY -> c.cycleLastCalendarDay
        BudgetCycleMode.FIFTH_BUSINESS_DAY -> c.cycleFifthBusinessDay
        BudgetCycleMode.DAY_25_BUSINESS -> c.cycleDay25
        BudgetCycleMode.DAY_20_BUSINESS -> c.cycleDay20
        BudgetCycleMode.DAY_15_BUSINESS -> c.cycleDay15
        BudgetCycleMode.DAY_10_BUSINESS -> c.cycleDay10
        BudgetCycleMode.DAY_5_BUSINESS -> c.cycleDay5
        BudgetCycleMode.CUSTOM_DAY -> "${c.cycleCustomDay} (${config.customDay})"
    }
}
