package com.samluiz.gyst.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.samluiz.gyst.domain.model.AdvisorConversation
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.ConversationMessageStatus
import com.samluiz.gyst.domain.model.ConversationTitleSource
import com.samluiz.gyst.domain.model.MonthlySummary
import com.samluiz.gyst.domain.model.ProviderCapabilities
import com.samluiz.gyst.domain.model.ProviderProfile
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.service.AdvisorAttachmentPickResult
import com.samluiz.gyst.domain.service.AdvisorConfig
import com.samluiz.gyst.domain.service.AdvisorMessage
import com.samluiz.gyst.domain.service.AdvisorRole
import com.samluiz.gyst.domain.service.AdvisorState
import com.samluiz.gyst.domain.service.curatedModelsForProvider
import com.samluiz.gyst.domain.usecase.CategoryDrift
import com.samluiz.gyst.presentation.MainState
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class)
class AdvisorVisualAuditTest {
    @Test
    fun renderAdvisor20MobileAndDesktopScreenshots() {
        val outDir = File("build/reports/gyst-audit/advisor-2.0").apply { mkdirs() }
        val now = Instant.parse("2026-12-09T15:00:00Z")
        val conversations =
            listOf(
                AdvisorConversation(
                    id = "conv-1",
                    title = "Planejamento do 13º e faturas",
                    titleSource = ConversationTitleSource.MANUAL,
                    createdAt = now,
                    updatedAt = now,
                    lastMessagePreview = "Preparei o lançamento do seu 13º salário...",
                ),
                AdvisorConversation(
                    id = "conv-2",
                    title = "Posso parcelar notebook em 10x?",
                    titleSource = ConversationTitleSource.MANUAL,
                    createdAt = now,
                    updatedAt = now,
                    lastMessagePreview = "Com a parcela de R$ 450,00, sua folga fica...",
                ),
                AdvisorConversation(
                    id = "conv-3",
                    title = "Onde economizar R$ 500/mês?",
                    titleSource = ConversationTitleSource.MANUAL,
                    createdAt = now,
                    updatedAt = now,
                    lastMessagePreview = "Alimentação e Delivery somam R$ 1.420...",
                ),
            )
        val profiles =
            listOf(
                ProviderProfile(
                    id = "gemini-default",
                    providerId = "gemini",
                    displayName = "Gemini",
                    baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                    model = "gemini-2.5-pro",
                    apiFormat = "CHAT_COMPLETIONS",
                    capabilities = ProviderCapabilities(textGeneration = true, streaming = true),
                    active = true,
                    createdAt = now,
                    updatedAt = now,
                ),
                ProviderProfile(
                    id = "openai-default",
                    providerId = "openai",
                    displayName = "OpenAI",
                    baseUrl = "https://api.openai.com/v1",
                    model = "gpt-4.1",
                    apiFormat = "RESPONSES",
                    capabilities = ProviderCapabilities(textGeneration = true, streaming = true),
                    active = false,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        val overviewBody =
            "Seu ciclo de dezembro está com **R$ 6.455,88 livres** (63,9% da renda). " +
                "Moradia representa 54% das despesas realizadas e em fevereiro a parcela da Farmácia termina, " +
                "liberando **R$ 333,00/mês**."
        val actionJson =
            "{\"type\":\"add_planned_income\",\"name\":\"13º Salário\"," +
                "\"amount\":4000.0,\"recurring_monthly\":false,\"expected_day\":20,\"start_month\":\"2026-12\"}"
        val advisorReply =
            "<current_date today=\"2026-12-14\" cycle_status=\"active\" />\n" +
                "Com o **13º salário de R$ 5.000,00** entrando em 18/12 e **R$ 0,00 a vencer**, " +
                "seu caixa livre do ciclo fecha em **R$ 4.663,48**:\n\n" +
                "| Indicador | Situação hoje | Após 13º (18/12) |\n" +
                "| :--- | :--- | :--- |\n" +
                "| **Renda do ciclo** | R$ 13.856,32 recebido | **R$ 18.856,32** (+R$ 5.000,00) |\n" +
                "| **Faturas pagas** | R$ 7.179,52 (4 cartões) | **R$ 0,00 pendente** |\n" +
                "| **Caixa real projetado** | Em conta + entradas − saídas | **R$ 7.820,48 livres** |\n\n" +
                "Preparei o lançamento abaixo. Basta confirmar para incluir no seu Saldo Previsto:\n\n" +
                "```gyst-action\n$actionJson\n```"
        val advisorStateWithChat =
            AdvisorState(
                config =
                    AdvisorConfig(
                        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                        model = "gemini-2.5-pro",
                        providerId = "gemini",
                        profileId = "gemini-default",
                    ),
                hasApiKey = true,
                overview =
                    AdvisorMessage(
                        id = "ov-1",
                        role = AdvisorRole.ADVISOR,
                        content = overviewBody,
                        status = ConversationMessageStatus.COMPLETED,
                    ),
                messages =
                    listOf(
                        AdvisorMessage(
                            id = "m-1",
                            role = AdvisorRole.USER,
                            content =
                                "Adiciona meu 13º salário de R$ 4.000 previsto para dia 20 de dezembro " +
                                    "e me diz quanto sobra no mês.",
                            status = ConversationMessageStatus.COMPLETED,
                        ),
                        AdvisorMessage(
                            id = "m-2",
                            role = AdvisorRole.ADVISOR,
                            modelId = "gemini-2.5-pro",
                            content = advisorReply,
                            status = ConversationMessageStatus.COMPLETED,
                        ),
                    ),
                conversations = conversations,
                selectedConversationId = "conv-1",
                providerProfiles = profiles,
                configuredProfileIds = setOf("gemini-default", "openai-default"),
                availableModels = curatedModelsForProvider("openrouter"),
                modelsFromApi = true,
            )

        val homeDrift =
            CategoryDrift(
                categoryId = "cat-home",
                currentCents = 198_540L,
                trailingAverageCents = 109_000L,
                driftPercent = 82,
            )
        val baseState =
            MainState(
                currentMonth = YearMonth(2026, 12),
                categories = listOf(Category("cat-home", "Moradia", CategoryType.FIXED)),
                categoryDrifts = mapOf("cat-home" to homeDrift),
                summary =
                    MonthlySummary(
                        yearMonth = YearMonth(2026, 12),
                        totalIncomeCents = 1_010_000L,
                        plannedTotalCents = 400_000L,
                        spentTotalCents = 364_412L,
                        commitmentsCents = 0L,
                        remainingTotalCents = 645_588L,
                        plannedIncomeCents = 1_000_000L,
                        loggedIncomeCents = 1_010_000L,
                        perCategory = emptyList(),
                    ),
                advisor = advisorStateWithChat,
            )

        val emptyChatState =
            baseState.copy(
                advisor = advisorStateWithChat.copy(messages = emptyList()),
            )

        val s = appStringsForLanguage("pt")

        renderShot(File(outDir, "advisor_mobile_dark.png"), 412, 860, "obsidian_brass", baseState, s)
        renderShot(File(outDir, "advisor_mobile_light.png"), 412, 860, "paper_editorial", emptyChatState, s)
        renderShot(File(outDir, "advisor_desktop_dark.png"), 1280, 800, "obsidian_brass", baseState, s)
        renderShot(File(outDir, "advisor_desktop_light.png"), 1280, 800, "paper_editorial", baseState, s)
        renderModelSelectorShot(File(outDir, "advisor_model_selector_dark.png"), 440, 520, "obsidian_brass", s)

        listOf(
            "advisor_mobile_dark.png",
            "advisor_mobile_light.png",
            "advisor_desktop_dark.png",
            "advisor_desktop_light.png",
            "advisor_model_selector_dark.png",
        ).forEach { name ->
            val file = File(outDir, name)
            assertTrue(file.exists() && file.length() > 5_000L, "Expected screenshot $name")
        }
    }

    private fun renderModelSelectorShot(
        output: File,
        widthDp: Int,
        heightDp: Int,
        themeMode: String,
        s: AppStrings,
    ) {
        val density = 2f
        val models = curatedModelsForProvider("openrouter")
        val scene =
            ImageComposeScene(
                width = (widthDp * density).toInt(),
                height = (heightDp * density).toInt(),
                density = Density(density),
            ) {
                GystTheme(themeMode = themeMode) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                    ) {
                        Box(modifier = Modifier.fillMaxSize().padding(18.dp)) {
                            AdvisorModelSelectorSection(
                                s = s,
                                selectedModelId = models.first().id,
                                models = models,
                                isLoading = false,
                                isFromApi = true,
                                onRefresh = {},
                                onSelectModel = {},
                            )
                        }
                    }
                }
            }
        try {
            val image = scene.render(nanoTime = 1_000_000_000L)
            val bytes = image.encodeToData(EncodedImageFormat.PNG)?.bytes ?: error("PNG encode failed")
            output.writeBytes(bytes)
        } finally {
            scene.close()
        }
    }

    private fun renderShot(
        output: File,
        widthDp: Int,
        heightDp: Int,
        themeMode: String,
        state: MainState,
        s: AppStrings,
    ) {
        val density = 2f
        val scene =
            ImageComposeScene(
                width = (widthDp * density).toInt(),
                height = (heightDp * density).toInt(),
                density = Density(density),
            ) {
                GystTheme(themeMode = themeMode) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onBackground,
                    ) {
                        Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                            AdvisorPlanningContent(
                                s = s,
                                state = state,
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
                                onSwitchProfile = {},
                                onApplyAction = {},
                                canAttachFiles = true,
                                onPickAttachment = { AdvisorAttachmentPickResult.Cancelled },
                                autoPromptConfig = false,
                            )
                        }
                    }
                }
            }
        try {
            // Render warm-up frames so async Markdown parser completes before capture
            scene.render(nanoTime = 0L)
            Thread.sleep(60)
            scene.render(nanoTime = 200_000_000L)
            Thread.sleep(60)
            val image = scene.render(nanoTime = 400_000_000L)
            val bytes = image.encodeToData(EncodedImageFormat.PNG)?.bytes ?: error("PNG encode failed")
            output.writeBytes(bytes)
        } finally {
            scene.close()
        }
    }
}
