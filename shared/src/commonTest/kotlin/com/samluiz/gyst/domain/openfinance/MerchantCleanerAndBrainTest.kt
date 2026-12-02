package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import kotlin.test.Test
import kotlin.test.assertEquals

class MerchantCleanerAndBrainTest {
    @Test
    fun cleansBrazilianBankPrefixesTerminalDigitsAndDuplicateStars() {
        assertEquals("Josi", MerchantCleaner.cleanDisplayTitle("Compra no débito|59960960Josi"))
        assertEquals("Subway", MerchantCleaner.cleanDisplayTitle("Compra no débito|SUBWAY"))
        assertEquals("Pague Menos 123", MerchantCleaner.cleanDisplayTitle("Compra no débito|PAGUE MENOS 123"))
        assertEquals("Pix • Ellen Silva", MerchantCleaner.cleanDisplayTitle("Transferência enviada pelo Pix|Ellen Silva"))
        assertEquals("Magalu", MerchantCleaner.cleanDisplayTitle("Magalu*Magalu Magazi"))
        assertEquals("iFood • Burger King (2/3)", MerchantCleaner.cleanDisplayTitle("Ifd*BURGER KING (2/3)"))
    }

    @Test
    fun categorizesKnownBrazilianMerchantsAndPicksSafeOutrosFallback() {
        val categories =
            listOf(
                Category("cat-help", "Ajuda", CategoryType.VARIABLE),
                Category("cat-health", "Saúde", CategoryType.ESSENTIAL),
                Category("cat-delivery", "Delivery", CategoryType.VARIABLE),
                Category("cat-car", "Carro", CategoryType.VARIABLE),
                Category("cat-subs", "Assinaturas", CategoryType.FIXED),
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
    }
}
