package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.normalizeTransactionText

/**
 * Curated catalog of major Brazilian banks and fintechs for automatic institution resolution
 * (including behind MeuPluggy proxy items) and crisp offline brand badges across Android & Desktop.
 */
enum class BrazilianBankBrand(
    val id: String,
    val displayName: String,
    val monogram: String,
    val accentHex: Long,
    val keywords: List<String>,
) {
    NUBANK(
        id = "nubank",
        displayName = "Nubank",
        monogram = "Nu",
        accentHex = 0xFF820AD1,
        keywords = listOf("nubank", "nu pagamentos", "nu financeira", "ultravioleta", "roxinho", "caixinha nu"),
    ),
    ITAU(
        id = "itau",
        displayName = "Itaú",
        monogram = "it",
        accentHex = 0xFFEC7000,
        keywords = listOf("itau", "itaucard", "uniclass", "personnalite", "iti ", "itaubanco", "latam pass itau", "azul itau"),
    ),
    CAIXA(
        id = "caixa",
        displayName = "Caixa",
        monogram = "CX",
        accentHex = 0xFF005CA9,
        keywords = listOf("caixa", "cef", "cartoes caixa", "caixa economica", "caixa tem", "elo caixa", "sim caixa"),
    ),
    MERCADO_PAGO(
        id = "mercado_pago",
        displayName = "Mercado Pago",
        monogram = "MP",
        accentHex = 0xFF009EE3,
        keywords = listOf("mercado pago", "mercadopago", "meli", "mercado livre"),
    ),
    INTER(
        id = "inter",
        displayName = "Inter",
        monogram = "in",
        accentHex = 0xFFFF7A00,
        keywords = listOf("banco inter", "intermedium", "inter black", "inter gold", "inter win", "inter "),
    ),
    BRADESCO(
        id = "bradesco",
        displayName = "Bradesco",
        monogram = "Br",
        accentHex = 0xFFCC092F,
        keywords = listOf("bradesco", "bradescard", "next ", "prime bradesco", "elo nanquim bradesco"),
    ),
    SANTANDER(
        id = "santander",
        displayName = "Santander",
        monogram = "St",
        accentHex = 0xFFEC0000,
        keywords = listOf("santander", "sx ", "unique santander", "unlimited santander", "way santander", "van gogh"),
    ),
    BANCO_DO_BRASIL(
        id = "banco_do_brasil",
        displayName = "Banco do Brasil",
        monogram = "BB",
        accentHex = 0xFFD4A800,
        keywords = listOf("banco do brasil", "ourocard", "bb ", "estilo bb"),
    ),
    C6_BANK(
        id = "c6_bank",
        displayName = "C6 Bank",
        monogram = "C6",
        accentHex = 0xFF4A4D52,
        keywords = listOf("c6 bank", "c6bank", "c6 carbon", "c6 "),
    ),
    BTG(
        id = "btg",
        displayName = "BTG Pactual",
        monogram = "BTG",
        accentHex = 0xFF1F5FA6,
        keywords = listOf("btg", "pactual"),
    ),
    PICPAY(
        id = "picpay",
        displayName = "PicPay",
        monogram = "PP",
        accentHex = 0xFF11C76F,
        keywords = listOf("picpay", "pic pay"),
    ),
    XP(
        id = "xp",
        displayName = "XP",
        monogram = "XP",
        accentHex = 0xFFC8A951,
        keywords = listOf("xp investimentos", "xp visa", "banco xp", "rico "),
    ),
    PAGBANK(
        id = "pagbank",
        displayName = "PagBank",
        monogram = "PB",
        accentHex = 0xFF00A859,
        keywords = listOf("pagbank", "pagseguro"),
    ),
    SICREDI(
        id = "sicredi",
        displayName = "Sicredi",
        monogram = "Si",
        accentHex = 0xFF3FA110,
        keywords = listOf("sicredi"),
    ),
    SICOOB(
        id = "sicoob",
        displayName = "Sicoob",
        monogram = "Sc",
        accentHex = 0xFF00AE9D,
        keywords = listOf("sicoob"),
    ),
    NEON(
        id = "neon",
        displayName = "Neon",
        monogram = "Ne",
        accentHex = 0xFF00A4D3,
        keywords = listOf("neon", "banco neon"),
    ),
    ;

    companion object {
        private val GENERIC_PROXY_TOKENS = setOf("meupluggy", "meu pluggy", "pluggy", "open finance")

        fun fromId(id: String?): BrazilianBankBrand? = entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }

        fun isGenericProxyName(raw: String?): Boolean {
            val norm = normalizeTransactionText(raw.orEmpty())
            return norm.isBlank() || norm in GENERIC_PROXY_TOKENS
        }

        /**
         * Attempts to resolve a known Brazilian bank brand from ordered text hints
         * (connector name, account marketing names, account names, transaction descriptors).
         */
        fun resolveFromHints(hints: Iterable<String?>): BrazilianBankBrand? {
            val cleaned =
                hints
                    .mapNotNull { it?.trim()?.takeIf(String::isNotBlank) }
                    .filterNot(::isGenericProxyName)
            for (hint in cleaned) {
                val norm = " ${normalizeTransactionText(hint)} "
                // Exact or contained match on display name / keywords
                entries.firstOrNull { brand ->
                    val nameNorm = normalizeTransactionText(brand.displayName)
                    norm.contains(" $nameNorm ") ||
                        norm.trim() == nameNorm ||
                        brand.keywords.any { kw ->
                            val kwNorm = normalizeTransactionText(kw)
                            kwNorm.isNotBlank() && norm.contains(kwNorm)
                        }
                }?.let { return it }
            }
            return null
        }
    }
}
