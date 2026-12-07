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
    val androidPackageNames: List<String> = emptyList(),
) {
    NUBANK(
        id = "nubank",
        displayName = "Nubank",
        monogram = "Nu",
        accentHex = 0xFF820AD1,
        keywords = listOf("nubank", "nu pagamentos", "nu financeira", "ultravioleta", "roxinho", "caixinha nu"),
        androidPackageNames = listOf("com.nu.production"),
    ),
    ITAU(
        id = "itau",
        displayName = "Itaú",
        monogram = "it",
        accentHex = 0xFFEC7000,
        keywords = listOf("itau", "itaucard", "uniclass", "personnalite", "iti ", "itaubanco", "latam pass itau", "azul itau"),
        androidPackageNames = listOf("com.itau", "com.itau.personnalite", "com.itau.iti", "com.itau.empresas"),
    ),
    CAIXA(
        id = "caixa",
        displayName = "Caixa",
        monogram = "CX",
        accentHex = 0xFF005CA9,
        keywords = listOf("caixa", "cef", "cartoes caixa", "caixa economica", "caixa tem", "elo caixa", "sim caixa"),
        androidPackageNames = listOf("br.com.gabba.Caixa", "br.gov.caixa.tem", "br.gov.caixa.cartoes"),
    ),
    MERCADO_PAGO(
        id = "mercado_pago",
        displayName = "Mercado Pago",
        monogram = "MP",
        accentHex = 0xFF009EE3,
        keywords = listOf("mercado pago", "mercadopago", "meli", "mercado livre"),
        androidPackageNames = listOf("com.mercadopago.wallet"),
    ),
    INTER(
        id = "inter",
        displayName = "Inter",
        monogram = "in",
        accentHex = 0xFFFF7A00,
        keywords = listOf("banco inter", "intermedium", "inter black", "inter gold", "inter win", "inter "),
        androidPackageNames = listOf("br.com.intermedium"),
    ),
    BRADESCO(
        id = "bradesco",
        displayName = "Bradesco",
        monogram = "Br",
        accentHex = 0xFFCC092F,
        keywords = listOf("bradesco", "bradescard", "next ", "prime bradesco", "elo nanquim bradesco"),
        androidPackageNames = listOf("com.bradesco", "br.com.bradesco.next"),
    ),
    SANTANDER(
        id = "santander",
        displayName = "Santander",
        monogram = "St",
        accentHex = 0xFFEC0000,
        keywords = listOf("santander", "sx ", "unique santander", "unlimited santander", "way santander", "van gogh"),
        androidPackageNames = listOf("com.santander.app", "br.com.santander.way"),
    ),
    BANCO_DO_BRASIL(
        id = "banco_do_brasil",
        displayName = "Banco do Brasil",
        monogram = "BB",
        accentHex = 0xFFD4A800,
        keywords = listOf("banco do brasil", "ourocard", "bb ", "estilo bb"),
        androidPackageNames = listOf("br.com.bb.android"),
    ),
    C6_BANK(
        id = "c6_bank",
        displayName = "C6 Bank",
        monogram = "C6",
        accentHex = 0xFF4A4D52,
        keywords = listOf("c6 bank", "c6bank", "c6 carbon", "c6 "),
        androidPackageNames = listOf("com.c6bank.app"),
    ),
    BTG(
        id = "btg",
        displayName = "BTG Pactual",
        monogram = "BTG",
        accentHex = 0xFF1F5FA6,
        keywords = listOf("btg", "pactual"),
        androidPackageNames = listOf("com.btg.pactual.banking"),
    ),
    PICPAY(
        id = "picpay",
        displayName = "PicPay",
        monogram = "PP",
        accentHex = 0xFF11C76F,
        keywords = listOf("picpay", "pic pay"),
        androidPackageNames = listOf("com.picpay"),
    ),
    XP(
        id = "xp",
        displayName = "XP",
        monogram = "XP",
        accentHex = 0xFFC8A951,
        keywords = listOf("xp investimentos", "xp visa", "banco xp", "rico "),
        androidPackageNames = listOf("br.com.xp.carteira"),
    ),
    PAGBANK(
        id = "pagbank",
        displayName = "PagBank",
        monogram = "PB",
        accentHex = 0xFF00A859,
        keywords = listOf("pagbank", "pagseguro"),
        androidPackageNames = listOf("br.com.uol.ps.myaccount"),
    ),
    SICREDI(
        id = "sicredi",
        displayName = "Sicredi",
        monogram = "Si",
        accentHex = 0xFF3FA110,
        keywords = listOf("sicredi"),
        androidPackageNames = listOf("br.com.sicredi.app"),
    ),
    SICOOB(
        id = "sicoob",
        displayName = "Sicoob",
        monogram = "Sc",
        accentHex = 0xFF00AE9D,
        keywords = listOf("sicoob"),
        androidPackageNames = listOf("br.com.sicoobnet"),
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

        private val COMPE_BANK_NAMES =
            mapOf(
                "001" to "Banco do Brasil",
                "004" to "Banco do Nordeste",
                "033" to "Santander",
                "041" to "Banrisul",
                "070" to "BRB",
                "077" to "Inter",
                "102" to "XP",
                "104" to "Caixa",
                "197" to "Stone",
                "208" to "BTG Pactual",
                "212" to "Original",
                "237" to "Bradesco",
                "260" to "Nubank",
                "290" to "PagBank",
                "318" to "BMG",
                "323" to "Mercado Pago",
                "336" to "C6 Bank",
                "341" to "Itaú",
                "348" to "XP",
                "380" to "PicPay",
                "403" to "Cora",
                "422" to "Safra",
                "623" to "Banco Pan",
                "655" to "Neon",
                "735" to "Neon",
                "748" to "Sicredi",
                "756" to "Sicoob",
            )

        private val LEADING_BANK_CODE_REGEX = Regex("^(\\d{1,3})(?=\\s*$|\\s*[•\\-/])")

        /**
         * Translates leading Brazilian COMPE routing codes (e.g. `"001"` -> `"Banco do Brasil (001)"`,
         * `"237 • Ag 3099"` -> `"Bradesco (237) • Ag 3099"`) into human-readable labels.
         */
        fun formatCompeRoutingInfo(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return trimmed
            val match = LEADING_BANK_CODE_REGEX.find(trimmed) ?: return trimmed
            val padded = match.groupValues[1].padStart(3, '0')
            val bankName = COMPE_BANK_NAMES[padded] ?: return trimmed
            val rest = trimmed.substring(match.range.last + 1)
            return "$bankName ($padded)$rest"
        }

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
