package com.samluiz.gyst.demo

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.app.GystRoot
import com.samluiz.gyst.app.GystTheme
import com.samluiz.gyst.app.GystThemePreset
import kotlinx.coroutines.delay
import org.koin.compose.KoinApplication

/** The real app below a slim strip that names it as a demo and exposes the language and theme. */
@Composable
internal fun DemoRoot(
    graph: DemoGraph,
    onReady: () -> Unit,
) {
    val state by graph.store.state.collectAsState()
    var blockedLinks by remember { mutableStateOf(0) }
    var showAppOnlyNotice by remember { mutableStateOf(false) }
    val appOnlyLinks =
        remember {
            object : UriHandler {
                override fun openUri(uri: String) {
                    blockedLinks++
                }
            }
        }

    LaunchedEffect(blockedLinks) {
        if (blockedLinks == 0) return@LaunchedEffect
        showAppOnlyNotice = true
        delay(NOTICE_MILLIS)
        showAppOnlyNotice = false
    }
    val isLoaded = state.summary != null && !state.isLoading
    LaunchedEffect(state.language, isLoaded) {
        if (isLoaded && graph.ledger.switchLabelsTo(state.language)) graph.store.refresh()
    }
    LaunchedEffect(isLoaded) {
        if (isLoaded) {
            repeat(FRAMES_BEFORE_READY) { withFrameNanos { } }
            onReady()
        }
    }

    val strings = demoStrings(state.language)
    GystTheme(themeMode = state.themeMode) {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            DemoStrip(
                strings = strings,
                isDark = GystThemePreset.fromId(state.themeMode).isDark,
                onToggleLanguage = { graph.store.setLanguage(if (state.language == LANGUAGE_EN) LANGUAGE_PT else LANGUAGE_EN) },
                onToggleTheme = {
                    val next =
                        if (GystThemePreset.fromId(state.themeMode).isDark) {
                            GystThemePreset.PAPER_EDITORIAL
                        } else {
                            GystThemePreset.OBSIDIAN_BRASS
                        }
                    graph.store.setThemeMode(next.id)
                },
            )
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                CompositionLocalProvider(LocalUriHandler provides appOnlyLinks) {
                    KoinApplication(application = { modules(graph.module()) }) { GystRoot() }
                }
                AppOnlyNotice(
                    visible = showAppOnlyNotice,
                    message = strings.appOnlyTitle,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 96.dp),
                )
            }
        }
    }
}

@Composable
private fun DemoStrip(
    strings: DemoStrings,
    isDark: Boolean,
    onToggleLanguage: () -> Unit,
    onToggleTheme: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(40.dp).padding(start = 18.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = strings.badge,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onToggleLanguage) {
            Text(text = strings.otherLanguage, style = MaterialTheme.typography.labelMedium)
        }
        IconButton(onClick = onToggleTheme, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = if (isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                contentDescription = if (isDark) strings.useLightTheme else strings.useDarkTheme,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AppOnlyNotice(
    visible: Boolean,
    message: String,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(visible = visible, modifier = modifier) {
        Surface(
            color = MaterialTheme.colorScheme.onSurface,
            contentColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

internal class DemoStrings(
    val badge: String,
    val otherLanguage: String,
    val useLightTheme: String,
    val useDarkTheme: String,
    val appOnlyTitle: String,
    val appOnlyMessage: String,
    val back: String,
)

internal fun demoStrings(languageCode: String): DemoStrings = if (languageCode == LANGUAGE_EN) englishStrings else portugueseStrings

private val portugueseStrings =
    DemoStrings(
        badge = "Demonstração · dados fictícios",
        otherLanguage = "English",
        useLightTheme = "Usar tema claro",
        useDarkTheme = "Usar tema escuro",
        appOnlyTitle = "Disponível só no aplicativo",
        appOnlyMessage = "Esta parte usa contas, credenciais ou recursos do aparelho. A demonstração não se conecta a nada.",
        back = "Voltar",
    )

private val englishStrings =
    DemoStrings(
        badge = "Demo · fictional data",
        otherLanguage = "Português",
        useLightTheme = "Use light theme",
        useDarkTheme = "Use dark theme",
        appOnlyTitle = "Only available in the app",
        appOnlyMessage = "This part uses accounts, credentials or device features. The demo does not connect to anything.",
        back = "Back",
    )

private const val NOTICE_MILLIS = 4_000L
private const val FRAMES_BEFORE_READY = 2
