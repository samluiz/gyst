package com.samluiz.gyst.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.audit.AuditConfig
import com.samluiz.gyst.audit.FinancialAuditHarness
import com.samluiz.gyst.domain.model.BudgetCycleMode
import com.samluiz.gyst.domain.model.CycleLifecycle
import com.samluiz.gyst.domain.model.FinancialCycle
import com.samluiz.gyst.domain.model.FinancialCycleConfig
import com.samluiz.gyst.domain.openfinance.LedgerMode
import com.samluiz.gyst.domain.service.AdvisorState
import com.samluiz.gyst.domain.service.AutomaticTransactionDetectionState
import com.samluiz.gyst.presentation.MainState
import com.samluiz.gyst.presentation.MainTab
import com.samluiz.gyst.presentation.PlanningSection
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class GystEndToEndVisualAuditTest {
    @Test
    fun endToEndOpenFinanceAuditAndMobileScreenshots() {
        val result = runBlocking { FinancialAuditHarness.run(AuditConfig()) }

        assertTrue(
            result.reportFile.exists() && result.reportFile.length() > 200L,
            "Expected audit report at ${result.reportFile.absolutePath}",
        )

        val shouldRender = System.getProperty("gyst.audit.renderScreenshots", "true").toBoolean()
        if (shouldRender) {
            renderAndVerifyScreenshots(result)
        }

        val failures = result.failedInvariants
        assertTrue(
            failures.isEmpty(),
            buildString {
                appendLine("Financial audit invariants failed (${failures.size}/${result.invariants.size}):")
                failures.forEach { fail ->
                    appendLine(" - [${fail.id}] ${fail.name}: ${fail.detail}")
                }
                appendLine("Full report: ${result.reportFile.absolutePath}")
            },
        )
    }

    private fun renderAndVerifyScreenshots(result: com.samluiz.gyst.audit.AuditRunResult) {
        val screenshotsDir = File(result.config.outputDir, "screenshots").apply { mkdirs() }
        val s = appStringsForLanguage("pt")

        val renderedFiles =
            listOf(
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "01_resumo_current_dark.png"),
                    state = result.currentMonthState,
                    tab = MainTab.SUMMARY,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 1840,
                ) {
                    ResumoTab(
                        s = s,
                        state = result.currentMonthState,
                        onSaveIncome = { _, _ -> },
                        onMarkSchedulePaid = {},
                    )
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "02_despesas_current_dark.png"),
                    state = result.currentMonthState,
                    tab = MainTab.EXPENSES,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 1120,
                ) {
                    RenderDespesas(s = s, state = result.currentMonthState, sectionIndex = 0)
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "03_despesas_next_month_dark.png"),
                    state = result.nextMonthState,
                    tab = MainTab.EXPENSES,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 1040,
                ) {
                    RenderDespesas(s = s, state = result.nextMonthState, sectionIndex = 0)
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "04_despesas_future_month_dark.png"),
                    state = result.futureMonthState,
                    tab = MainTab.EXPENSES,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 960,
                ) {
                    RenderDespesas(s = s, state = result.futureMonthState, sectionIndex = 0)
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "05_fixos_dark.png"),
                    state = result.currentMonthState,
                    tab = MainTab.EXPENSES,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 915,
                ) {
                    RenderDespesas(s = s, state = result.currentMonthState, sectionIndex = 2)
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "06_parcelas_dark.png"),
                    state = result.currentMonthState,
                    tab = MainTab.EXPENSES,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 915,
                ) {
                    RenderDespesas(s = s, state = result.currentMonthState, sectionIndex = 3)
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "07_planejamento_futuro_fixos_dark.png"),
                    state = result.currentMonthState,
                    tab = MainTab.PLANNING,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 1620,
                ) {
                    RenderPlanning(s = s, state = result.currentMonthState, section = PlanningSection.FUTURE)
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "08_planejamento_futuro_teto_dark.png"),
                    state = result.variableCapState,
                    tab = MainTab.PLANNING,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 1620,
                ) {
                    RenderPlanning(s = s, state = result.variableCapState, section = PlanningSection.FUTURE)
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "09_despesas_current_light.png"),
                    state = result.currentMonthState,
                    tab = MainTab.EXPENSES,
                    themeMode = "paper_editorial",
                    s = s,
                    heightDp = 1040,
                ) {
                    RenderDespesas(s = s, state = result.currentMonthState, sectionIndex = 0)
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "10_resumo_current_light.png"),
                    state = result.currentMonthState,
                    tab = MainTab.SUMMARY,
                    themeMode = "paper_editorial",
                    s = s,
                    heightDp = 1840,
                ) {
                    ResumoTab(
                        s = s,
                        state = result.currentMonthState,
                        onSaveIncome = { _, _ -> },
                        onMarkSchedulePaid = {},
                    )
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "11_perfil_ciclo_custom_dark.png"),
                    state =
                        result.currentMonthState.copy(
                            cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.CUSTOM_DAY, customDay = 28),
                        ),
                    tab = MainTab.PROFILE,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 1100,
                ) {
                    ProfileTab(
                        s = s,
                        state =
                            result.currentMonthState.copy(
                                cycleConfig = FinancialCycleConfig(mode = BudgetCycleMode.CUSTOM_DAY, customDay = 28),
                            ),
                        automaticDetectionState = AutomaticTransactionDetectionState(),
                        onSetLanguage = {},
                        onSetTheme = {},
                        onSetFinancialCycle = { _, _, _ -> },
                        onCheckForUpdates = {},
                        onStartUpdate = {},
                        onSignInGoogle = {},
                        onSignOutGoogle = {},
                        onSyncGoogleDrive = {},
                        onRestoreGoogleDrive = {},
                        onSyncGoogleSheets = {},
                        onSetGoogleSheetsAutoSync = {},
                        onOpenOpenFinance = {},
                        onSetLedgerMode = {},
                        onSyncOpenFinance = {},
                        onSetOpenFinanceAutoImport = {},
                        onSetOpenFinanceLiveSync = {},
                        onResetLocalData = {},
                        onExportCsv = {},
                        onOpenAdvisor = {},
                        onOpenAutomaticDetectionSettings = {},
                        onOpenPendingSuggestions = {},
                    )
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "12_consultor_desconectado_dark.png"),
                    state = result.currentMonthState.copy(advisor = AdvisorState()),
                    tab = MainTab.PLANNING,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 915,
                ) {
                    AdvisorPlanningContent(
                        s = s,
                        state = result.currentMonthState.copy(advisor = AdvisorState()),
                        onConfigure = { _, _ -> },
                        onAsk = { _, _ -> },
                        onEnsureOverview = { _, _ -> },
                        onCreateConversation = {},
                        onSelectConversation = {},
                        onRenameConversation = { _, _ -> },
                        onDeleteConversation = {},
                        onRetryMessage = { _, _ -> },
                        onCancelResponse = {},
                        onDisconnect = {},
                        autoPromptConfig = false,
                    )
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "13_consultor_provedores_dark.png"),
                    state = result.currentMonthState.copy(advisor = AdvisorState()),
                    tab = MainTab.PLANNING,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 915,
                ) {
                    AdvisorPlanningContent(
                        s = s,
                        state = result.currentMonthState.copy(advisor = AdvisorState()),
                        onConfigure = { _, _ -> },
                        onAsk = { _, _ -> },
                        onEnsureOverview = { _, _ -> },
                        onCreateConversation = {},
                        onSelectConversation = {},
                        onRenameConversation = { _, _ -> },
                        onDeleteConversation = {},
                        onRetryMessage = { _, _ -> },
                        onCancelResponse = {},
                        onDisconnect = {},
                        autoPromptConfig = true,
                    )
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "14_resumo_ciclo_fechado_dark.png"),
                    state =
                        result.prevMonthState.copy(
                            summary =
                                result.prevMonthState.summary?.copy(
                                    cycleLifecycle = CycleLifecycle.CLOSED,
                                    explicitPlannedIncomeCents = 1_050_000L,
                                ),
                        ),
                    tab = MainTab.SUMMARY,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 960,
                ) {
                    val closedState =
                        result.prevMonthState.copy(
                            summary =
                                result.prevMonthState.summary?.copy(
                                    cycleLifecycle = CycleLifecycle.CLOSED,
                                    explicitPlannedIncomeCents = 1_050_000L,
                                ),
                        )
                    ResumoTab(
                        s = s,
                        state = closedState,
                        onSaveIncome = { _, _ -> },
                        onMarkSchedulePaid = {},
                    )
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "15_onboarding_welcome_dark.png"),
                    state = result.currentMonthState,
                    tab = MainTab.SUMMARY,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 915,
                    fullScreenOverlay = true,
                ) {
                    OnboardingScreen(
                        s = s,
                        currentMonth = result.currentMonthState.currentMonth,
                        initialCycleConfig = FinancialCycleConfig(BudgetCycleMode.PENULTIMATE_BUSINESS_DAY, 28),
                        initialLedgerMode = LedgerMode.OPEN_FINANCE,
                        onSkip = {},
                        onComplete = { _, _, _, _ -> },
                        initialStep = 0,
                    )
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "16_onboarding_mode_dark.png"),
                    state = result.currentMonthState,
                    tab = MainTab.SUMMARY,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 915,
                    fullScreenOverlay = true,
                ) {
                    OnboardingScreen(
                        s = s,
                        currentMonth = result.currentMonthState.currentMonth,
                        initialCycleConfig = FinancialCycleConfig(BudgetCycleMode.PENULTIMATE_BUSINESS_DAY, 28),
                        initialLedgerMode = LedgerMode.OPEN_FINANCE,
                        onSkip = {},
                        onComplete = { _, _, _, _ -> },
                        initialStep = 2,
                    )
                },
                renderMobileScreen(
                    outputFile = File(screenshotsDir, "17_pluggy_guide_dialog_dark.png"),
                    state = result.currentMonthState,
                    tab = MainTab.PROFILE,
                    themeMode = "obsidian_brass",
                    s = s,
                    heightDp = 1120,
                    fullScreenOverlay = true,
                ) {
                    PluggyConnectionGuideDialog(
                        s = s,
                        onClose = {},
                        onReadyToConnect = {},
                    )
                },
            )

        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        renderedFiles.forEach { file ->
            assertTrue(file.exists() && file.length() > 4_000L, "Screenshot too small or missing: ${file.name}")
            val header = file.inputStream().use { input -> ByteArray(8).also { input.read(it) } }
            assertTrue(header.contentEquals(pngHeader), "Invalid PNG header in ${file.name}")
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun renderMobileScreen(
        outputFile: File,
        state: MainState,
        tab: MainTab,
        themeMode: String,
        s: AppStrings,
        widthDp: Int = 412,
        heightDp: Int = 915,
        densityScale: Float = 2.0f,
        fullScreenOverlay: Boolean = false,
        content: @Composable () -> Unit,
    ): File {
        val widthPx = (widthDp * densityScale).toInt()
        val heightPx = (heightDp * densityScale).toInt()
        val scene =
            ImageComposeScene(
                width = widthPx,
                height = heightPx,
                density = Density(densityScale),
                content = {
                    GystTheme(themeMode = themeMode) {
                        if (fullScreenOverlay) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                content()
                            }
                        } else {
                            val cycleRangeHint =
                                if (state.cycleConfig.isCustomCycle) {
                                    val (start, end) = FinancialCycle.bounds(state.currentMonth, state.cycleConfig)
                                    val crossYear = start.year != end.year
                                    "${formatLocalDateShort(start, s.languageCode, includeYear = crossYear)} – " +
                                        formatLocalDateShort(end, s.languageCode, includeYear = crossYear)
                                } else {
                                    null
                                }
                            Scaffold(
                                containerColor = MaterialTheme.colorScheme.background,
                                bottomBar = { BottomNav(s = s, selected = tab, onSelect = {}) },
                            ) { innerPadding ->
                                Column(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .padding(innerPadding)
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Header(
                                        s = s,
                                        month = capitalizeFirst(formatYearMonthHuman(state.currentMonth, s.languageCode)),
                                        cycleRangeHint = cycleRangeHint,
                                        onPrev = {},
                                        onNext = {},
                                        onToday = {},
                                        showMonthSelector = true,
                                    )
                                    Box(modifier = Modifier.weight(1f)) {
                                        content()
                                    }
                                }
                            }
                        }
                    }
                },
            )
        try {
            // Advance frames past Compose chart enter animations (~700–900ms) so bars/donuts settle at 100%
            val frameTimesNanos =
                longArrayOf(
                    0L,
                    16_000_000L,
                    120_000_000L,
                    400_000_000L,
                    850_000_000L,
                    1_350_000_000L,
                )
            var image = scene.render(nanoTime = frameTimesNanos.first())
            for (i in 1 until frameTimesNanos.size) {
                image = scene.render(nanoTime = frameTimesNanos[i])
            }
            val data =
                image.encodeToData(EncodedImageFormat.PNG)
                    ?: error("Failed to encode PNG for ${outputFile.name}")
            outputFile.parentFile?.mkdirs()
            outputFile.writeBytes(data.bytes)
        } finally {
            scene.close()
        }
        return outputFile
    }

    @Composable
    private fun RenderDespesas(
        s: AppStrings,
        state: MainState,
        sectionIndex: Int,
    ) {
        DespesasTab(
            s = s,
            state = state,
            selectedSectionIndex = sectionIndex,
            onSelectedSectionChange = {},
            onLoadMoreExpenses = {},
            onAddExpense = { _, _, _, _, _, _, _ -> },
            onAddIncomeEntry = { _, _, _, _, _ -> },
            onUpdateIncomeEntry = { _, _, _, _, _, _ -> },
            onDeleteIncomeEntry = {},
            onAddCreditCard = { _, _, _, _ -> },
            onAddCategory = { _, _ -> },
            onUpdateCategory = { _, _, _ -> },
            onDeleteCategory = { _, _ -> },
            onAddSubscription = { _, _, _, _, _, _, _, _ -> },
            onAddInstallment = { _, _, _, _, _ -> },
            onUpdateExpense = { _, _, _, _, _, _, _, _ -> },
            onDeleteExpense = {},
            onUpdateSubscription = { _, _, _, _, _, _, _, _, _ -> },
            onDeleteSubscription = {},
            onUpdateInstallment = { _, _, _, _, _, _ -> },
            onDeleteInstallment = {},
            onDuplicateExpense = {},
            onDuplicateSubscription = {},
            onDuplicateInstallment = {},
            onOpenImageImport = {},
            onOpenStatementImport = {},
        )
    }

    @Composable
    private fun RenderPlanning(
        s: AppStrings,
        state: MainState,
        section: PlanningSection,
    ) {
        PlanningTab(
            s = s,
            state = state,
            selectedSection = section,
            onSelectSection = {},
            onConfigureAdvisor = { _, _ -> },
            onAskAdvisor = { _, _ -> },
            onEnsureAdvisorOverview = { _, _ -> },
            onCreateAdvisorConversation = {},
            onSelectAdvisorConversation = {},
            onRenameAdvisorConversation = { _, _ -> },
            onDeleteAdvisorConversation = {},
            onRetryAdvisorMessage = { _, _ -> },
            onCancelAdvisorResponse = {},
            onDisconnectAdvisor = {},
        )
    }
}
