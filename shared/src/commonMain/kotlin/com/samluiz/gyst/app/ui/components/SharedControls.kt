package com.samluiz.gyst.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Canvas-first editorial band without unnecessary box chrome. Uses tracked eyebrow typography
 * and crisp hairline rules for quiet visual hierarchy.
 */
@Composable
internal fun EditorialSection(
    eyebrow: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    onHelpClick: (() -> Unit)? = null,
    helpContentDescription: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    showBottomRule: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalGystPalette.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = eyebrow.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    onHelpClick?.let { onHelp ->
                        SectionHelpBadge(
                            onClick = onHelp,
                            contentDescription = helpContentDescription,
                        )
                    }
                }
                subtitle?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke()
        }
        content()
        if (showBottomRule) {
            HairlineDivider(modifier = Modifier.padding(top = 6.dp), color = palette.hairline)
        }
    }
}

@Composable
private fun SectionHelpBadge(
    onClick: () -> Unit,
    contentDescription: String?,
) {
    Box(
        modifier =
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.HelpOutline,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
internal fun HairlineDivider(
    modifier: Modifier = Modifier,
    color: Color = LocalGystPalette.current.hairline,
) {
    HorizontalDivider(modifier = modifier.fillMaxWidth(), thickness = 1.dp, color = color)
}

@Composable
internal fun StatusPill(
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    showDot: Boolean = true,
) {
    Row(
        modifier =
            modifier
                .clip(RoundedCornerShape(999.dp))
                .background(accentColor.copy(alpha = 0.12f))
                .border(1.dp, accentColor.copy(alpha = 0.28f), RoundedCornerShape(999.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showDot) {
            Box(
                modifier =
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ThemeSwatchGrid(
    selectedThemeId: String,
    onSelectTheme: (String) -> Unit,
    labelForPreset: (GystThemePreset) -> String,
    modifier: Modifier = Modifier,
) {
    val active = GystThemePreset.fromId(selectedThemeId)
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GystThemePreset.entries.forEach { preset ->
            val selected = preset == active
            Row(
                modifier =
                    Modifier
                        .widthIn(min = 136.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                LocalGystPalette.current.surfaceSubtle
                            },
                        )
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color =
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    LocalGystPalette.current.hairline
                                },
                            shape = RoundedCornerShape(8.dp),
                        )
                        .clickable { onSelectTheme(preset.id) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(preset.previewBackground)
                            .border(1.dp, preset.previewAccent.copy(alpha = 0.55f), RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(preset.previewAccent),
                    )
                }
                Text(
                    text = labelForPreset(preset),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PanelCard(
    title: String,
    icon: ImageVector? = null,
    truncateTitle: Boolean = true,
    autoShrinkTitle: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    borderColor: Color = LocalGystPalette.current.hairline,
    modifier: Modifier = Modifier,
    onHelpClick: (() -> Unit)? = null,
    helpContentDescription: String? = null,
    headerCenter: (@Composable () -> Unit)? = null,
    headerTrailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val resolvedTitleStyle =
        when {
            !autoShrinkTitle -> MaterialTheme.typography.titleSmall
            title.length > 18 -> MaterialTheme.typography.labelMedium
            title.length > 12 -> MaterialTheme.typography.labelLarge
            else -> MaterialTheme.typography.titleSmall
        }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(10.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (title.isNotBlank() || icon != null || headerCenter != null || headerTrailing != null) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            icon?.let { Icon(it, contentDescription = null, tint = accentColor, modifier = Modifier.size(15.dp)) }
                            if (title.isNotBlank()) {
                                Text(
                                    title,
                                    style = resolvedTitleStyle,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = if (truncateTitle) TextOverflow.Ellipsis else TextOverflow.Visible,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                            onHelpClick?.let { onHelp ->
                                SectionHelpBadge(
                                    onClick = onHelp,
                                    contentDescription = helpContentDescription,
                                )
                            }
                        }
                        headerTrailing?.invoke()
                    }
                    Box(modifier = Modifier.align(Alignment.Center)) {
                        headerCenter?.invoke()
                    }
                }
            }
            content()
        }
    }
}

@Composable
internal fun CompactInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: (() -> Unit)? = null,
    isWarning: Boolean = false,
    supportingText: String? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var fieldValue by remember(value) {
        mutableStateOf(TextFieldValue(text = value, selection = TextRange(value.length)))
    }
    val displayedValue =
        if (fieldValue.text == value) {
            fieldValue
        } else {
            TextFieldValue(text = value, selection = TextRange(value.length))
        }
    var focusHandled by remember { mutableStateOf(false) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (label.isNotBlank()) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        BasicTextField(
            value = displayedValue,
            onValueChange = {
                fieldValue = it
                onValueChange(it.text)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions =
                KeyboardActions(
                    onDone = { onImeAction?.invoke() },
                    onNext = { onImeAction?.invoke() },
                ),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .onFocusChanged {
                        focused = it.isFocused
                        val shouldMoveCursorToEnd =
                            it.isFocused &&
                                !focusHandled &&
                                displayedValue.text.isNotEmpty() &&
                                displayedValue.selection.start == 0 &&
                                displayedValue.selection.end == 0
                        if (shouldMoveCursorToEnd) {
                            fieldValue = displayedValue.copy(selection = TextRange(displayedValue.text.length))
                        }
                        focusHandled = it.isFocused
                    }
                    .heightIn(min = 38.dp)
                    .border(
                        1.dp,
                        when {
                            isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                            isWarning -> gystWarningColor().copy(alpha = 0.75f)
                            focused -> MaterialTheme.colorScheme.primary
                            else -> LocalGystPalette.current.hairline
                        },
                        RoundedCornerShape(8.dp),
                    )
                    .background(
                        if (focused) {
                            LocalGystPalette.current.surfaceElevated
                        } else {
                            LocalGystPalette.current.surfaceSubtle
                        },
                        RoundedCornerShape(8.dp),
                    ),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    innerTextField()
                }
            },
        )
        supportingText?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color =
                    when {
                        isError -> MaterialTheme.colorScheme.error
                        isWarning -> gystWarningColor()
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}

@Composable
internal fun CompactMoneyInput(
    centsDigits: String,
    onCentsDigitsChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    isWarning: Boolean = false,
    supportingText: String? = null,
) {
    var fieldValue by remember(centsDigits) {
        val formatted = formatBrlFromCentsDigits(centsDigits)
        mutableStateOf(TextFieldValue(text = formatted, selection = TextRange(formatted.length)))
    }
    var focused by remember { mutableStateOf(false) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BasicTextField(
            value = fieldValue,
            onValueChange = { typed ->
                val digits = typed.text.filter(Char::isDigit)
                onCentsDigitsChange(digits)
                val formatted = formatBrlFromCentsDigits(digits)
                fieldValue = TextFieldValue(text = formatted, selection = TextRange(formatted.length))
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .heightIn(min = 38.dp)
                    .border(
                        1.dp,
                        when {
                            isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                            isWarning -> gystWarningColor().copy(alpha = 0.75f)
                            focused -> MaterialTheme.colorScheme.primary
                            else -> LocalGystPalette.current.hairline
                        },
                        RoundedCornerShape(8.dp),
                    )
                    .background(
                        if (focused) {
                            LocalGystPalette.current.surfaceElevated
                        } else {
                            LocalGystPalette.current.surfaceSubtle
                        },
                        RoundedCornerShape(8.dp),
                    ),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    innerTextField()
                }
            },
        )
        supportingText?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color =
                    when {
                        isError -> MaterialTheme.colorScheme.error
                        isWarning -> gystWarningColor()
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}

@Composable
internal fun CompactPrimaryButton(
    text: String,
    enabled: Boolean = true,
    loading: Boolean = false,
    compact: Boolean = false,
    squared: Boolean = false,
    subtle: Boolean = false,
    danger: Boolean = false,
    leadingContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val filledPrimary = !subtle && !danger && squared
    val containerColor =
        when {
            filledPrimary -> MaterialTheme.colorScheme.primary
            danger && !subtle -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
            subtle && squared -> LocalGystPalette.current.surfaceElevated
            else -> Color.Transparent
        }
    val contentColor =
        when {
            filledPrimary -> MaterialTheme.colorScheme.onPrimary
            danger -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.primary
        }
    val borderStroke =
        when {
            filledPrimary -> null
            danger && squared -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
            subtle && squared -> BorderStroke(1.dp, LocalGystPalette.current.hairline)
            else -> null
        }

    TextButton(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = RoundedCornerShape(8.dp),
        border = borderStroke,
        colors =
            ButtonDefaults.textButtonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = containerColor.copy(alpha = 0.45f),
                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        contentPadding =
            PaddingValues(
                horizontal = if (compact || subtle) 10.dp else 14.dp,
                vertical = if (compact || subtle) 5.dp else 8.dp,
            ),
        modifier = modifier.heightIn(min = if (compact) 38.dp else 44.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier = Modifier.size(15.dp),
                color = contentColor,
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                leadingContent?.invoke()
                Text(
                    text,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun IconCompactButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean = true,
    compact: Boolean = false,
    subtle: Boolean = false,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(if (subtle || compact) 2.dp else 4.dp),
        shape = RoundedCornerShape(8.dp),
        colors =
            ButtonDefaults.textButtonColors(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                disabledContainerColor = Color.Transparent,
            ),
        modifier = modifier.sizeIn(minWidth = 40.dp, minHeight = 40.dp),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(if (subtle || compact) 16.dp else 18.dp))
    }
}

@Composable
private fun DialogHeaderTitle(
    title: String,
    onClose: () -> Unit,
    closeLabel: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconCompactButton(
            onClick = onClose,
            icon = Icons.Default.Close,
            contentDescription = closeLabel,
            compact = true,
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun AppDialog(
    title: String,
    onClose: () -> Unit,
    closeLabel: String,
    maxWidth: Dp = 420.dp,
    scrollable: Boolean = true,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismissRequest) {
        Card(
            modifier = Modifier.fillMaxWidth().widthIn(max = maxWidth).padding(horizontal = 8.dp, vertical = 12.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, LocalGystPalette.current.hairline),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DialogHeaderTitle(title = title, onClose = onClose, closeLabel = closeLabel)
                HairlineDivider()
                Column(
                    modifier =
                        Modifier
                            .weight(1f, fill = false)
                            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun AppToggleChip(
    selected: Boolean,
    onClick: () -> Unit,
    text: String,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        label = {
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        colors =
            FilterChipDefaults.filterChipColors(
                containerColor = Color.Transparent,
                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selectedLabelColor = MaterialTheme.colorScheme.primary,
                iconColor = MaterialTheme.colorScheme.primary,
                selectedLeadingIconColor = MaterialTheme.colorScheme.primary,
                selectedTrailingIconColor = MaterialTheme.colorScheme.primary,
            ),
        border =
            FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = selected,
                borderColor = LocalGystPalette.current.hairline,
                selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                borderWidth = 1.dp,
                selectedBorderWidth = 1.dp,
            ),
    )
}

@Composable
internal fun appSwitchColors() =
    SwitchDefaults.colors(
        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
        checkedTrackColor = MaterialTheme.colorScheme.primary,
        checkedBorderColor = MaterialTheme.colorScheme.primary,
        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
        uncheckedTrackColor = LocalGystPalette.current.surfaceElevated,
        uncheckedBorderColor = LocalGystPalette.current.hairline,
    )
