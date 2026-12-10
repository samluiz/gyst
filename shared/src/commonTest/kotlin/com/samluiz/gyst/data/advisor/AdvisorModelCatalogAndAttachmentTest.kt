package com.samluiz.gyst.data.advisor

import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.service.AdvisorApiFormat
import com.samluiz.gyst.domain.service.AdvisorAttachment
import com.samluiz.gyst.domain.service.AdvisorAttachmentKind
import com.samluiz.gyst.domain.service.AdvisorFinancialContext
import com.samluiz.gyst.domain.service.AdvisorPendingBillContext
import com.samluiz.gyst.domain.service.AiFileInput
import com.samluiz.gyst.domain.service.AiImageInput
import com.samluiz.gyst.domain.service.AiMessage
import com.samluiz.gyst.domain.service.AiMessageRole
import com.samluiz.gyst.domain.service.AiProviderFailureCode
import com.samluiz.gyst.domain.service.classifyAdvisorAttachmentKind
import com.samluiz.gyst.domain.service.classifyAndSortAdvisorModels
import com.samluiz.gyst.domain.service.prepareAttachmentTextContext
import com.samluiz.gyst.domain.service.selectDefaultNewestFreeModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AdvisorModelCatalogAndAttachmentTest {
    @Test
    fun parsesOpenRouterModelsSeparatesFreeAndPaidAndSelectsNewestFree() {
        val rawJson =
            """
            {
              "data": [
                {
                  "id": "openai/text-embedding-3-large",
                  "name": "Embedding",
                  "created": 1770000000,
                  "pricing": {"prompt": "0.0001", "completion": "0"}
                },
                {
                  "id": "anthropic/claude-sonnet-4",
                  "name": "Claude Sonnet 4",
                  "created": 1775000000,
                  "pricing": {"prompt": "0.000003", "completion": "0.000015"},
                  "architecture": {"input_modalities": ["text", "image"]}
                },
                {
                  "id": "meta-llama/llama-3.3-70b:free",
                  "name": "Llama 3.3 Free",
                  "created": 1750000000,
                  "pricing": {"prompt": "0", "completion": "0"}
                },
                {
                  "id": "google/gemini-2.5-flash:free",
                  "name": "Gemini 2.5 Flash Free",
                  "created": 1772000000,
                  "pricing": {"prompt": "0", "completion": "0"},
                  "architecture": {"input_modalities": ["text", "image"]}
                }
              ]
            }
            """.trimIndent()

        val client = OpenAiCompatibleModelCatalogClient()
        val parsed = classifyAndSortAdvisorModels(client.parseModelsResponse(rawJson, "openrouter"))

        // Embedding model filtered out
        assertEquals(3, parsed.size)
        // Free models come first, newest free on top
        assertEquals("google/gemini-2.5-flash:free", parsed[0].id)
        assertTrue(parsed[0].isFree)
        assertTrue(parsed[0].supportsVision)
        assertEquals("meta-llama/llama-3.3-70b:free", parsed[1].id)
        assertTrue(parsed[1].isFree)
        assertEquals("anthropic/claude-sonnet-4", parsed[2].id)
        assertFalse(parsed[2].isFree)

        val defaultModel = selectDefaultNewestFreeModel(parsed)
        assertEquals("google/gemini-2.5-flash:free", defaultModel?.id)
    }

    @Test
    fun classifiesAttachmentsAndExtractsStructuredCsvTransactions() {
        assertEquals(AdvisorAttachmentKind.IMAGE, classifyAdvisorAttachmentKind("nota.jpg", "image/jpeg"))
        assertEquals(AdvisorAttachmentKind.PDF, classifyAdvisorAttachmentKind("extrato.pdf", "application/pdf"))
        assertEquals(AdvisorAttachmentKind.STATEMENT_TEXT, classifyAdvisorAttachmentKind("fatura.ofx", "application/octet-stream"))
        assertEquals(AdvisorAttachmentKind.STATEMENT_TEXT, classifyAdvisorAttachmentKind("fatura.csv", "text/csv"))

        val csv =
            """
            Data,Descrição,Valor
            2026-12-01,Supermercado Central,-245.90
            2026-12-02,Salário,8000.00
            """.trimIndent()
        val attachment =
            AdvisorAttachment(
                id = "att-1",
                fileName = "extrato.csv",
                mimeType = "text/csv",
                kind = AdvisorAttachmentKind.STATEMENT_TEXT,
                bytes = csv.encodeToByteArray(),
                extractedText = csv,
            )
        val context = prepareAttachmentTextContext(attachment)
        assertNotNull(context)
        assertTrue(context.contains("Supermercado Central"))
        assertTrue(context.contains("245,90"))
    }

    @Test
    fun serializesMultimodalImagesAndPdfInChatCompletionsAndResponses() {
        val msg =
            AiMessage(
                role = AiMessageRole.USER,
                content = "Analise a nota e o PDF.",
                images = listOf(AiImageInput("img-1", "image/png", byteArrayOf(1, 2, 3))),
                files = listOf(AiFileInput("extrato.pdf", "application/pdf", byteArrayOf(4, 5, 6))),
            )

        val chatBody =
            AdvisorApiFormat.CHAT_COMPLETIONS.protocol().textRequestBody(
                model = "gemini-2.5-flash",
                instructions = "System",
                messages = listOf(msg),
                stream = false,
            ).toString()
        assertTrue(chatBody.contains("image_url"))
        assertTrue(chatBody.contains("data:image/png;base64,"))
        assertTrue(chatBody.contains("\"type\":\"file\""))
        assertTrue(chatBody.contains("data:application/pdf;base64,"))

        val responsesBody =
            AdvisorApiFormat.RESPONSES.protocol().textRequestBody(
                model = "gpt-5.4-mini",
                instructions = "System",
                messages = listOf(msg),
                stream = false,
            ).toString()
        assertTrue(responsesBody.contains("input_image"))
        assertTrue(responsesBody.contains("input_file"))
        assertTrue(responsesBody.contains("extrato.pdf"))
    }

    @Test
    fun parsesGeminiArrayErrorPayloadAsRateLimitedWithDetail() {
        val geminiArrayError =
            """
            [
              {
                "error": {
                  "code": 429,
                  "message": "You exceeded your current quota, please check your plan.",
                  "status": "RESOURCE_EXHAUSTED"
                }
              }
            ]
            """.trimIndent()
        val client = OpenAiCompatibleProviderClient()
        val ex = client.parseProviderErrorPayload(geminiArrayError, httpStatusCode = 429, retryAfterSeconds = 15)
        assertEquals(AiProviderFailureCode.RATE_LIMITED, ex.code)
        assertEquals(429, ex.httpStatusCode)
        assertEquals("RESOURCE_EXHAUSTED", ex.providerErrorCode)
        assertEquals(15L, ex.retryAfterSeconds)
        assertTrue(ex.message.orEmpty().contains("quota"))
    }

    @Test
    fun promptIncludesCurrentDatePendingBillsAndChronologicalGuardrail() {
        val context =
            AdvisorFinancialContext(
                month = YearMonth(2026, 12),
                summary = null,
                forecast = emptyList(),
                activeSubscriptions = 0,
                activeInstallments = 0,
                nextFreedCashMonth = null,
                nextFreedCashCents = 0L,
                categoryBreakdown = emptyList(),
                previousMonthComparison = null,
                recordedMonthCount = 3,
                todayDate = "2026-12-09",
                cycleElapsedDays = 13,
                cycleTotalDays = 33,
                cycleRemainingDays = 20,
                dailyFreeBudgetCents = 18_855L,
                pendingBills =
                    listOf(
                        AdvisorPendingBillContext(
                            name = "Internet Fibra",
                            kind = "SUBSCRIPTION",
                            amountCents = 12_990L,
                            dueDate = "2026-12-20",
                        ),
                    ),
            )
        val prompt = AdvisorPromptBuilder.conversation(context, "pt")
        assertTrue(prompt.contains("today=\"2026-12-09\""))
        assertTrue(prompt.contains("cycle_remaining_days=\"20\""))
        assertTrue(prompt.contains("daily_free_budget=\"R$ 188,55\""))
        assertTrue(prompt.contains("<pending_bills>"))
        assertTrue(prompt.contains("Internet Fibra"))
        assertTrue(prompt.contains("Rigor cronológico obrigatório"))
    }
}
