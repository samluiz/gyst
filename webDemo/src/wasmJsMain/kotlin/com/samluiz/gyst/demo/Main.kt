@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.samluiz.gyst.demo

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.ComposeViewport
import com.samluiz.gyst.app.GystThemePreset
import com.samluiz.gyst.logging.AppLogger
import gyst.shared.generated.resources.Res
import gyst.shared.generated.resources.ibm_plex_sans_medium
import gyst.shared.generated.resources.ibm_plex_sans_regular
import gyst.shared.generated.resources.ibm_plex_sans_semibold
import gyst.shared.generated.resources.plus_jakarta_sans_bold
import gyst.shared.generated.resources.plus_jakarta_sans_semibold
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.preloadFont
import kotlin.time.Clock

/** Resolved by `index.html` from the query string and the visitor's preferences. */
@JsFun("() => globalThis.gystDemo.language")
private external fun requestedLanguage(): String

@JsFun("() => globalThis.gystDemo.theme")
private external fun requestedTheme(): String

@JsFun("() => globalThis.gystDemo.ready()")
private external fun notifyReady()

fun main() {
    AppLogger.clearSinks(includeConsole = false)
    MainScope().launch {
        val now = Clock.System.now()
        val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val language = requestedLanguage()
        val ledger = InMemoryLedger(labelLanguage = language)
        ledger.settings.setString("app.theme", initialPreset().id)
        DemoSeed(ledger, today, now, language).populate()
        showApp(DemoGraph(ledger))
    }
}

private fun initialPreset(): GystThemePreset =
    if (requestedTheme() == "light") GystThemePreset.PAPER_EDITORIAL else GystThemePreset.OBSIDIAN_BRASS

@OptIn(ExperimentalComposeUiApi::class, ExperimentalResourceApi::class)
private fun showApp(graph: DemoGraph) {
    ComposeViewport(viewportContainerId = "app") {
        // Fonts arrive over fetch; composing earlier would paint once with a fallback and then reflow.
        // Weights match GystTheme, otherwise each file would be downloaded twice.
        val fonts =
            listOf(
                preloadFont(Res.font.ibm_plex_sans_regular),
                preloadFont(Res.font.ibm_plex_sans_medium, FontWeight.Medium),
                preloadFont(Res.font.ibm_plex_sans_semibold, FontWeight.SemiBold),
                preloadFont(Res.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
                preloadFont(Res.font.plus_jakarta_sans_bold, FontWeight.Bold),
            )
        if (fonts.all { it.value != null }) DemoRoot(graph, onReady = ::notifyReady)
    }
}
