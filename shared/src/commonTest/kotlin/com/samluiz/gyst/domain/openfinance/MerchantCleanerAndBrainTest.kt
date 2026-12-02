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

    @Test
    fun categorizesExpandedBrazilianDefaultCatalogWithHighPrecision() {
        val categories = com.samluiz.gyst.domain.usecase.DefaultCategoryCatalog.missingRecommendedCategories(emptyList(), "pt")

        assertEquals(14, categories.size)
        // Custom synonym preservation: existing "Comida" prevents duplicating "Alimentação"
        val customUserCategories =
            listOf(
                Category("c1", "Moradia", CategoryType.ESSENTIAL),
                Category("c2", "Comida", CategoryType.VARIABLE),
                Category("c3", "Vestuário", CategoryType.VARIABLE),
                Category("c4", "Compras", CategoryType.VARIABLE),
                Category("c5", "Outros", CategoryType.VARIABLE),
            )
        val missing = com.samluiz.gyst.domain.usecase.DefaultCategoryCatalog.missingRecommendedCategories(customUserCategories, "pt")
        assertFalse(missing.any { it.name == "Alimentação" })
        assertFalse(missing.any { it.name == "Vestuário" })
        assertFalse(missing.any { it.name == "Compras" })
        assertTrue(missing.any { it.name == "Saúde" })
        assertTrue(missing.any { it.name == "Lazer" })
        assertTrue(missing.any { it.name == "Educação" })
        assertTrue(missing.any { it.name == "Pets" })

        fun resolve(
            desc: String,
            cnae: String? = null,
            providerCat: String? = null,
        ): String? =
            BrazilianMerchantBrain.resolveBestCategoryId(
                description = desc,
                merchantName = null,
                businessName = null,
                counterpartyName = null,
                cnae = cnae,
                providerCategory = providerCat,
                categories = categories,
            )

        assertEquals("cat_pets", resolve("EVO Animais e Cia (2/2)", providerCat = "Gyms and fitness centers"))
        assertEquals("cat_pets", resolve("CLINICA VETERINARIA RACAO E CIA", providerCat = "Pet supplies and vet"))
        assertEquals("cat_saude", resolve("Drogaria Globo 1/3"))
        assertEquals("cat_saude", resolve("Atacadao Toureirofarma"))
        assertEquals("cat_alimentacao", resolve("Mlp Aiqfome-Pizzaria", cnae = "6203", providerCat = "Digital services"))
        assertEquals("cat_alimentacao", resolve("Outback Shopping"))
        assertEquals("cat_lazer", resolve("Microsoft Xbox", cnae = "6203", providerCat = "Digital services"))
        assertEquals("cat_lazer", resolve("Hotel Central", cnae = "5510", providerCat = "Accomodation"))
        assertEquals("cat_assinaturas", resolve("Microsoft Subscription", providerCat = "Digital services"))
        assertEquals("cat_assinaturas", resolve("Amazon AWS Servicos Br", providerCat = "Bookstore"))
        assertEquals("cat_compras", resolve("Amazon Marketplace", providerCat = "Bookstore"))
        assertEquals("cat_compras", resolve("Lojas Americanas", cnae = "4711", providerCat = "Food and drinks"))
        assertEquals("cat_vestuario", resolve("Cea Ppi 336 Ecpc"))
        assertEquals("cat_vestuario", resolve("Mooz Solucoe Oboticari"))
        assertEquals("cat_vestuario", resolve("Pix • Boticario Produtos de Beleza"))
        assertEquals("cat_mercado", resolve("Supermercado da Familia"))
        assertEquals("cat_vestuario", resolve("Clube Melissa"))
        assertEquals("cat_educacao", resolve("Livraria Leitura"))
        assertEquals("cat_educacao", resolve("Ser Educacional"))
        assertEquals("cat_moradia", resolve("Servicos Hidraulicos MEI", cnae = "4322000", providerCat = "Services"))
        assertEquals("cat_transporte", resolve("Auto Posto Central", providerCat = "Gas stations"))
    }

    @Test
    fun structuredIso18245MccCategorizesCardMerchantsAndOverridesWrongProviderCategory() {
        val categories = com.samluiz.gyst.domain.usecase.DefaultCategoryCatalog.missingRecommendedCategories(emptyList(), "pt")

        fun resolveWithMcc(
            desc: String,
            mcc: Int?,
            providerCat: String? = null,
        ): String? =
            BrazilianMerchantBrain.resolveBestCategoryId(
                description = desc,
                merchantName = null,
                businessName = null,
                counterpartyName = null,
                cnae = null,
                providerCategory = providerCat,
                categories = categories,
                payeeMcc = mcc,
            )

        // ISO 18245 MCC 0742 (Veterinary Services) beats Pluggy's erroneous "Gyms and fitness centers" on "EVO"
        assertEquals("cat_pets", resolveWithMcc("EVO", mcc = 742, providerCat = "Gyms and fitness centers"))
        assertEquals("cat_saude", resolveWithMcc("FARMACIA LOCAL LTDA", mcc = 5912, providerCat = "Shopping"))
        assertEquals("cat_moradia", resolveWithMcc("PARNAIBA GAS", mcc = 5983, providerCat = "Shopping"))
        assertEquals("cat_vestuario", resolveWithMcc("PLENA MAQUIAGENS", mcc = 5977, providerCat = "Shopping"))
        assertEquals("cat_lazer", resolveWithMcc("CINE PARNAIBA", mcc = 7832, providerCat = null))
        assertEquals("cat_assinaturas", resolveWithMcc("CLOUD PROVIDER XYZ", mcc = 4816, providerCat = "Bookstore"))
        assertEquals("cat_mercado", resolveWithMcc("ACOUGUE ALEXANDRE", mcc = 5422, providerCat = null))
    }
}
