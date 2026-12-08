package com.samluiz.gyst.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun ConnectAiMcpGuideDialog(
    s: AppStrings,
    onDismiss: () -> Unit,
) {
    val mcp = s.mcp
    val palette = LocalGystPalette.current
    val clipboard = LocalClipboardManager.current
    var readOnly by remember { mutableStateOf(false) }
    var httpMode by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    val configSnippet =
        remember(readOnly, httpMode) {
            if (httpMode) {
                val roFlag = if (readOnly) " --read-only" else ""
                """
                # 1. Start Streamable HTTP server:
                ./gyst-mcp/bin/mcpServer --http --port=8787 --token=YOUR_SECRET$roFlag

                # 2. Client MCP config (via Tailscale/Cloudflare/Railway):
                {
                  "mcpServers": {
                    "gyst": {
                      "url": "https://your-host/mcp",
                      "headers": {
                        "Authorization": "Bearer YOUR_SECRET"
                      }
                    }
                  }
                }
                """.trimIndent()
            } else {
                val argsJson = if (readOnly) """["--read-only"]""" else "[]"
                """
                {
                  "mcpServers": {
                    "gyst": {
                      "command": "/path/to/gyst-mcp/bin/mcpServer",
                      "args": $argsJson
                    }
                  }
                }
                """.trimIndent()
            }
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = mcp.dialogTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = mcp.dialogIntro,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                McpGuideStep(title = mcp.step1Title, body = mcp.step1Body)
                McpGuideStep(title = mcp.step2Title, body = mcp.step2Body)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactPrimaryButton(
                        text = "Stdio (Local)",
                        compact = true,
                        subtle = httpMode,
                        squared = true,
                        onClick = {
                            httpMode = false
                            copied = false
                        },
                    )
                    CompactPrimaryButton(
                        text = "Streamable HTTP",
                        compact = true,
                        subtle = !httpMode,
                        squared = true,
                        onClick = {
                            httpMode = true
                            copied = false
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = mcp.readOnlyToggleLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = readOnly,
                        onCheckedChange = {
                            readOnly = it
                            copied = false
                        },
                        modifier = Modifier.scale(0.82f),
                        colors = appSwitchColors(),
                    )
                }

                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .border(1.dp, palette.hairline, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = configSnippet,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    CompactPrimaryButton(
                        text = if (copied) mcp.copiedFeedback else mcp.copyConfigButton,
                        compact = true,
                        subtle = copied,
                        squared = true,
                        onClick = {
                            clipboard.setText(AnnotatedString(configSnippet))
                            copied = true
                        },
                    )
                }

                McpGuideStep(title = mcp.step3Title, body = mcp.step3Body)
                McpGuideStep(title = mcp.capabilitiesTitle, body = mcp.capabilitiesBody)

                Text(
                    text = mcp.mobileSyncNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            CompactPrimaryButton(
                text = s.close,
                compact = true,
                squared = true,
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun McpGuideStep(
    title: String,
    body: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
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
