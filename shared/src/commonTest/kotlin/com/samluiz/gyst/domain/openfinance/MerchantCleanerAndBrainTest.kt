package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MerchantCleanerAndBrainTest {
    @Test
    fun cleansBrazilianBankPrefixesTerminalDigitsGenericPixAndDuplicateStars() {
        assertEquals("Josi", MerchantCleaner.cleanDisplayTitle("Compra no débito|59960960Josi"))
        assertEquals("Subway", MerchantCleaner.cleanDisplayTitle("Compra no débito|SUBWAY"))
        assertEquals("Pague Menos 123", MerchantCleaner.cleanDisplayTitle("Compra no débito|PAGUE MENOS 123"))
        assertEquals("Pix • Ellen Silva", MerchantCleaner.cleanDisplayTitle("Transferência enviada pelo Pix|Ellen Silva"))
        assertEquals("Pix • Fulano Silva", MerchantCleaner.cleanDisplayTitle("Pix enviado Fulano Silva"))
        assertEquals("Magalu", MerchantCleaner.cleanDisplayTitle("Magalu*Magalu Magazi"))
        assertEquals("iFood • Burger King (2/3)", MerchantCleaner.cleanDisplayTitle("Ifd*BURGER KING (2/3)"))
        assertEquals(
            "Equatorial Piaui Distribuidora de Energia",
            MerchantCleaner.cleanDisplayTitle(
                rawDescription = "Pagamento de Pix QR Code",
                merchantBusinessName = "EQUATORIAL PIAUI DISTRIBUIDORA DE ENERGIA S.A",
            ),
        )
        assertEquals(
            "Renascer Administradora e Corretora de Imoveis",
            MerchantCleaner.cleanDisplayTitle("Pagamento de boleto RENASCER ADMINISTRADORA E CORRETORA DE IMOVEIS LTD"),
        )
    }

    @Test
    fun categorizesKnownMerchantsCnaeProviderCategoryAndSafeOutrosFallback() {
        val categories =
            listOf(
                Category("cat-help", "Ajuda", CategoryType.VARIABLE),
                Category("cat-housing", "Moradia", CategoryType.ESSENTIAL),
                Category("cat-health", "Saúde", CategoryType.ESSENTIAL),
                Category("cat-delivery", "Delivery", CategoryType.VARIABLE),
                Category("cat-car", "Carro", CategoryType.VARIABLE),
                Category("cat-subs", "Assinaturas", CategoryType.FIXED),
                Category("cat-clothing", "Vestuário", CategoryType.VARIABLE),
                Category("cat-shopping", "Compras", CategoryType.VARIABLE),
                Category("cat-other", "Outros", CategoryType.VARIABLE),
            )

        assertEquals(
            "cat-health",
            BrazilianMerchantBrain.suggestCategoryId("Compra no débito|PAGUE MENOS", null, categories),
        )
        assertEquals(
            "cat-delivery",
            BrazilianMerchantBrain.suggestCategoryId("Compra no débito|SUBWAY", null, categories),
        )
        assertEquals(
            "cat-car",
            BrazilianMerchantBrain.suggestCategoryId("Uber *Trip", null, categories),
        )
        assertEquals(
            "cat-subs",
            BrazilianMerchantBrain.suggestCategoryId("Netflix.Com", null, categories),
        )
        assertEquals(
            "cat-shopping",
            BrazilianMerchantBrain.suggestCategoryId("Magalu*Magalu Magazi", null, categories),
        )
        assertEquals("cat-other", BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories))

        // IBGE CNAE + Pluggy provider category unified resolution
        assertEquals(
            "cat-housing",
            BrazilianMerchantBrain.resolveBestCategoryId(
                description = "Pagamento de Pix QR Code",
                merchantName = null,
                businessName = "EQUATORIAL PIAUI DISTRIBUIDORA DE ENERGIA S.A",
                counterpartyName = null,
                cnae = "3514000",
                providerCategory = "Electricity",
                categories = categories,
            ),
        )
        assertEquals(
            "cat-housing",
            BrazilianMerchantBrain.resolveBestCategoryId(
                description = "Pagamento de boleto",
                merchantName = null,
                businessName = "RENASCER ADMINISTRADORA E CORRETORA DE IMOVEIS LTDA",
                counterpartyName = null,
                cnae = "6821801",
                providerCategory = "Services",
                categories = categories,
            ),
        )
        assertEquals(
            "cat-clothing",
            BrazilianMerchantBrain.suggestCategoryByCnae("4772500", categories),
        )
        assertEquals(
            "cat-housing",
            OpenFinanceTransactionMapper.matchProviderCategory("Electricity", categories),
        )
        assertEquals(
            "cat-other",
            OpenFinanceTransactionMapper.matchProviderCategory("Services", categories),
        )
    }

    @Test
    fun detectsEssentialRecurringUtilityAndHousingBillsAndFormatsCompeCodes() {
        assertTrue(
            BrazilianMerchantBrain.isEssentialRecurringBill(
                description = "Pagamento de Pix QR Code",
                cnae = "3514000",
                providerCategory = "Electricity",
            ),
        )
        assertTrue(
            BrazilianMerchantBrain.isEssentialRecurringBill(
                description = "Pagamento de boleto RENASCER IMOVEIS",
                cnae = "6821801",
            ),
        )
        assertFalse(
            BrazilianMerchantBrain.isEssentialRecurringBill(
                description = "Subway",
                cnae = "5611201",
                providerCategory = "Eating out",
            ),
        )
        // Gas stations must NEVER be flagged as essential recurring bills nor matched as Telecom ("tim" in "valentim")
        assertFalse(
            BrazilianMerchantBrain.isEssentialRecurringBill(
                description = "Pagamento Posto valentim",
                providerCategory = "Gas",
            ),
        )
        assertFalse(
            BrazilianMerchantBrain.isEssentialRecurringBill(
                description = "Pagamento Posto evandro",
                cnae = "4731800",
                providerCategory = "Gas",
            ),
        )
        assertTrue(BrazilianMerchantBrain.isFuelMerchant("Pagamento Posto valentim"))
        val gasCats =
            listOf(
                Category("cat-subs", "Assinaturas", CategoryType.FIXED),
                Category("cat-car", "Carro", CategoryType.VARIABLE),
            )
        assertEquals(
            "cat-car",
            BrazilianMerchantBrain.suggestCategoryId("Pagamento Posto valentim", null, gasCats),
        )
        // Real ISP ("servicos de rede") remains essential, whereas a one-off electronics shop does not
        assertTrue(
            BrazilianMerchantBrain.isEssentialRecurringBill(
                description = "Pix • Client Co Servicos de Rede Nordeste",
            ),
        )
        assertFalse(
            BrazilianMerchantBrain.isEssentialRecurringBill(
                description = "Pix • Loja Solucoes Eletronicas",
                providerCategory = "Telecommunications",
            ),
        )

        assertEquals("Banco do Brasil (001)", BrazilianBankBrand.formatCompeRoutingInfo("001"))
        assertEquals(
            "Bradesco (237) • Ag 3099 • Cc 00004131-9",
            BrazilianBankBrand.formatCompeRoutingInfo("237 • Ag 3099 • Cc 00004131-9"),
        )
    }
}
