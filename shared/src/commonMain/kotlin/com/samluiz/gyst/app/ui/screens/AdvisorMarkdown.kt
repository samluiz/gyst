package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberMarkdownState
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

@Composable
internal fun AdvisorMarkdown(
    content: String,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val prepared = remember(content) { prepareAdvisorMarkdown(content) }
    val markdownState = rememberMarkdownState(prepared, retainState = true, immediate = true)
    val colors = MaterialTheme.colorScheme
    val tableStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface)

    SelectionContainer {
        Markdown(
            markdownState = markdownState,
            modifier = modifier.fillMaxWidth(),
            components =
                markdownComponents(
                    table = { model ->
                        AdvisorMarkdownTable(
                            content = model.content,
                            node = model.node,
                            style = tableStyle,
                        )
                    },
                ),
            colors =
                markdownColor(
                    text = colors.onSurface,
                    codeBackground = colors.surfaceVariant.copy(alpha = 0.7f),
                    dividerColor = colors.outlineVariant,
                    tableBackground = colors.surfaceVariant.copy(alpha = 0.35f),
                ),
            typography =
                markdownTypography(
                    h1 = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    h2 = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    h3 = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    h4 = textStyle.copy(fontWeight = FontWeight.Bold),
                    h5 = textStyle.copy(fontWeight = FontWeight.Bold),
                    h6 = textStyle.copy(fontWeight = FontWeight.SemiBold),
                    text = textStyle,
                    paragraph = textStyle,
                    ordered = textStyle,
                    bullet = textStyle,
                    list = textStyle,
                    quote = textStyle.copy(fontStyle = FontStyle.Italic, color = colors.onSurfaceVariant),
                    code = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    inlineCode = textStyle.copy(fontFamily = FontFamily.Monospace),
                    textLink =
                        TextLinkStyles(
                            style =
                                textStyle
                                    .copy(
                                        color = colors.primary,
                                        fontWeight = FontWeight.Medium,
                                        textDecoration = TextDecoration.Underline,
                                    ).toSpanStyle(),
                        ),
                    table = tableStyle,
                ),
        )
    }
}

@Composable
private fun AdvisorMarkdownTable(
    content: String,
    node: ASTNode,
    style: TextStyle,
) {
    val colors = MaterialTheme.colorScheme
    val settings = annotatorSettings()
    val headerNode = remember(node) { node.children.firstOrNull { it.type == GFMElementTypes.HEADER } }
    val rowNodes = remember(node) { node.children.filter { it.type == GFMElementTypes.ROW } }
    val headerCells =
        remember(headerNode) {
            headerNode?.children?.filter { it.type == GFMTokenTypes.CELL }.orEmpty()
        }
    val dataRows =
        remember(rowNodes) {
            rowNodes.map { row -> row.children.filter { it.type == GFMTokenTypes.CELL } }
        }
    val columnCount =
        remember(headerCells, dataRows) {
            maxOf(headerCells.size, dataRows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
        }
    val columnWeights =
        remember(content, headerCells, dataRows, columnCount) {
            IntArray(columnCount) { colIdx ->
                val headerLen =
                    headerCells.getOrNull(colIdx)?.let { cell ->
                        val start = cell.startOffset.coerceIn(0, content.length)
                        val end = cell.endOffset.coerceIn(0, content.length)
                        content.substring(start, end).trim().length
                    } ?: 8
                val maxBodyLen =
                    dataRows.maxOfOrNull { row ->
                        row.getOrNull(colIdx)?.let { cell ->
                            val start = cell.startOffset.coerceIn(0, content.length)
                            val end = cell.endOffset.coerceIn(0, content.length)
                            content.substring(start, end).trim().length
                        } ?: 0
                    } ?: 0
                maxOf(headerLen, maxBodyLen).coerceIn(10, 48)
            }
        }

    val colWidths =
        remember(columnWeights, columnCount) {
            val minColDp = if (columnCount <= 2) 156.dp else 132.dp
            val maxColDp = 240.dp
            columnWeights.map { chars ->
                (86 + chars * 3).dp.coerceIn(minColDp, maxColDp)
            }
        }
    val totalTableWidth = remember(colWidths) { colWidths.fold(0.dp) { acc, dp -> acc + dp } }
    val scrollState = rememberScrollState()
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .clip(shape)
                .background(colors.surfaceVariant.copy(alpha = 0.28f))
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), shape)
                .horizontalScroll(scrollState),
        contentAlignment = Alignment.TopStart,
    ) {
        Column(modifier = Modifier.width(totalTableWidth)) {
            if (headerCells.isNotEmpty()) {
                Row(
                    modifier =
                        Modifier
                            .width(totalTableWidth)
                            .background(colors.surfaceVariant.copy(alpha = 0.62f))
                            .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.Top,
                ) {
                    for (colIdx in 0 until columnCount) {
                        val cellNode = headerCells.getOrNull(colIdx)
                        Box(
                            modifier =
                                Modifier
                                    .width(colWidths[colIdx])
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            if (cellNode != null) {
                                val annotated =
                                    content.buildMarkdownAnnotatedString(
                                        textNode = cellNode,
                                        style = style.copy(fontWeight = FontWeight.SemiBold),
                                        annotatorSettings = settings,
                                    )
                                Text(
                                    text = annotated,
                                    style = style.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.onSurface,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.8f), thickness = 1.dp)
            }

            dataRows.forEachIndexed { rowIdx, cells ->
                Row(
                    modifier =
                        Modifier
                            .width(totalTableWidth)
                            .background(
                                if (rowIdx % 2 == 1) {
                                    colors.surfaceVariant.copy(alpha = 0.22f)
                                } else {
                                    colors.surface.copy(alpha = 0.0f)
                                },
                            )
                            .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.Top,
                ) {
                    for (colIdx in 0 until columnCount) {
                        val cellNode = cells.getOrNull(colIdx)
                        Box(
                            modifier =
                                Modifier
                                    .width(colWidths[colIdx])
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            if (cellNode != null) {
                                val annotated =
                                    content.buildMarkdownAnnotatedString(
                                        textNode = cellNode,
                                        style = style,
                                        annotatorSettings = settings,
                                    )
                                Text(
                                    text = annotated,
                                    style = style,
                                    color = colors.onSurface,
                                )
                            }
                        }
                    }
                }
                if (rowIdx < dataRows.lastIndex) {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f), thickness = 0.5.dp)
                }
            }
        }
    }
}

private val incompleteRealPrefix = Regex("""\bR[ \u00A0]+(?=\d)""")
private val htmlBreakTag = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
private val leakedContextXmlTagNames =
    listOf(
        "financial_context",
        "current_date",
        "data_quality",
        "current_month",
        "cycle_cash_flow",
        "previous_month",
        "portfolio",
        "bank_accounts",
        "bank_account",
        "savings_reserves",
        "savings_goals",
        "credit_card_bills",
        "categories",
        "largest_current_month_expenses",
        "active_commitments",
        "planned_incomes",
        "received_incomes",
        "planned_expenses",
        "pending_bills",
        "twelve_month_forecast",
    ).joinToString("|")
private val leakedContextXmlTag =
    Regex(
        """`*</?(?:$leakedContextXmlTagNames)(?:\s+[^>]*)?\s*/?>`*""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

internal fun prepareAdvisorMarkdown(content: String): String {
    val withoutLeakedXml =
        leakedContextXmlTag
            .replace(content, "")
            .replace(Regex("""^\s+"""), "")
    val normalizedBreaks = htmlBreakTag.replace(withoutLeakedXml, " · ")
    val completedCurrencyPrefixes =
        incompleteRealPrefix.replace(normalizedBreaks) {
            "R${'$'} "
        }

    return buildString(completedCurrencyPrefixes.length) {
        completedCurrencyPrefixes.forEachIndexed { index, character ->
            val isUnescapedRealSymbol =
                character == '$' &&
                    index > 0 &&
                    completedCurrencyPrefixes[index - 1] == 'R' &&
                    (index < 2 || completedCurrencyPrefixes[index - 2] != '\\')
            if (isUnescapedRealSymbol) append('\\')
            append(character)
        }
    }
}
