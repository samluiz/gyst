package com.samluiz.gyst.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samluiz.gyst.presentation.AppNavigator
import com.samluiz.gyst.presentation.MainStore
import com.samluiz.gyst.presentation.MainTab

data class DesktopCommandItem(
    val id: String,
    val label: String,
    val description: String,
    val shortcut: String? = null,
    val keywords: List<String> = emptyList(),
    val onExecute: () -> Unit,
)

fun buildDesktopCommandItems(
    navigator: AppNavigator,
    store: MainStore,
    onDismiss: () -> Unit,
): List<DesktopCommandItem> =
    listOf(
        DesktopCommandItem(
            id = "nav_summary",
            label = "Resumo",
            description = "Visão geral do ciclo financeiro atual",
            shortcut = "Ctrl+1",
            keywords = listOf("summary", "home", "inicio", "painel", "ciclo"),
            onExecute = {
                navigator.selectTab(MainTab.SUMMARY)
                onDismiss()
            },
        ),
        DesktopCommandItem(
            id = "nav_expenses",
            label = "Despesas",
            description = "Lançamentos, faturas e receitas do ciclo",
            shortcut = "Ctrl+2",
            keywords = listOf("expenses", "gastos", "extrato", "fatura", "receitas"),
            onExecute = {
                navigator.selectTab(MainTab.EXPENSES)
                onDismiss()
            },
        ),
        DesktopCommandItem(
            id = "nav_planning",
            label = "Planejamento",
            description = "Previsão futura, metas e reservas",
            shortcut = "Ctrl+3",
            keywords = listOf("planning", "metas", "futuro", "previsao", "orcamento"),
            onExecute = {
                navigator.selectTab(MainTab.PLANNING)
                onDismiss()
            },
        ),
        DesktopCommandItem(
            id = "nav_profile",
            label = "Perfil",
            description = "Configurações, cartões, importação e sincronização",
            shortcut = "Ctrl+4",
            keywords = listOf("profile", "config", "ajustes", "importar", "csv", "ofx"),
            onExecute = {
                navigator.selectTab(MainTab.PROFILE)
                onDismiss()
            },
        ),
        DesktopCommandItem(
            id = "action_new_expense",
            label = "Nova Despesa",
            description = "Abrir despesas para registrar um novo lançamento",
            shortcut = "Ctrl+N",
            keywords = listOf("new", "add", "criar", "lancamento", "gasto", "adicionar"),
            onExecute = {
                navigator.selectTab(MainTab.EXPENSES)
                onDismiss()
            },
        ),
        DesktopCommandItem(
            id = "action_sync_open_finance",
            label = "Sincronizar Open Finance",
            description = "Atualizar transações e faturas conectadas",
            keywords = listOf("sync", "open finance", "pluggy", "atualizar", "banco"),
            onExecute = {
                store.syncOpenFinance(forceRefreshUpstream = true)
                onDismiss()
            },
        ),
        DesktopCommandItem(
            id = "action_open_advisor",
            label = "Consultor IA",
            description = "Abrir assistente financeiro no Planejamento",
            keywords = listOf("advisor", "ai", "ia", "assistente", "chat", "consultor"),
            onExecute = {
                navigator.openAdvisor()
                onDismiss()
            },
        ),
    )

@Composable
fun DesktopCommandPaletteOverlay(
    commands: List<DesktopCommandItem>,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }

    val filtered =
        remember(query, commands) {
            val trimmed = query.trim().lowercase()
            if (trimmed.isEmpty()) {
                commands
            } else {
                commands.filter { item ->
                    item.label.lowercase().contains(trimmed) ||
                        item.description.lowercase().contains(trimmed) ||
                        item.keywords.any { it.lowercase().contains(trimmed) }
                }
            }
        }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    LaunchedEffect(filtered.size) {
        selectedIndex =
            when {
                filtered.isEmpty() -> 0
                selectedIndex >= filtered.size -> filtered.lastIndex
                else -> selectedIndex
            }
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.52f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Surface(
            modifier =
                Modifier
                    .padding(top = 88.dp, start = 24.dp, end = 24.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Escape -> {
                                onDismiss()
                                true
                            }
                            Key.DirectionDown -> {
                                if (filtered.isNotEmpty()) {
                                    selectedIndex = (selectedIndex + 1) % filtered.size
                                }
                                true
                            }
                            Key.DirectionUp -> {
                                if (filtered.isNotEmpty()) {
                                    selectedIndex =
                                        if (selectedIndex - 1 < 0) filtered.lastIndex else selectedIndex - 1
                                }
                                true
                            }
                            Key.Enter -> {
                                filtered.getOrNull(selectedIndex)?.onExecute?.invoke()
                                true
                            }
                            else -> false
                        }
                    },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            shadowElevation = 24.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        selectedIndex = 0
                    },
                    placeholder = {
                        Text(
                            text = "Buscar comando ou ir para...",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                            .focusRequester(focusRequester),
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                if (filtered.isEmpty()) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Nenhum comando encontrado",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 340.dp)
                                .padding(vertical = 6.dp, horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        itemsIndexed(filtered, key = { _, item -> item.id }) { index, item ->
                            val isSelected = index == selectedIndex
                            val containerColor =
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                } else {
                                    Color.Transparent
                                }
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(containerColor)
                                        .clickable { item.onExecute() }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color =
                                            if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = item.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (!item.shortcut.isNullOrBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    ) {
                                        Text(
                                            text = item.shortcut,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "↑↓ Navegar  •  Enter Executar  •  Esc Fechar",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Ctrl+K",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
