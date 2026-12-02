package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.normalizeTransactionText

/**
 * Turns noisy Brazilian Open Finance / bank statement strings (e.g.
 * `"Compra no débito|59960960Josi..."`, `"Transferência enviada pelo Pix|Ellen..."`,
 * `"Magalu*Magalu Magazi"`, `"Compra no débito|SUBWAY"`) into crisp, human-readable titles
 * while keeping the original raw descriptor preserved in [OpenFinanceEntityMetadata.descriptionRaw].
 */
object MerchantCleaner {
    private val INSTALLMENT_SUFFIX_REGEX = Regex("\\s*\\((\\d{1,2}/\\d{1,2})\\)\\s*$")
    private val LEADING_NOISE_PREFIXES =
        listOf(
            Regex(
                "^(?:compra\\s+no\\s+d[eé]bito|compra\\s+d[eé]bito|compra\\s+no\\s+cr[eé]dito|compra\\s+cart[aã]o)\\s*[|:\\-–]\\s*",
                RegexOption.IGNORE_CASE,
            ),
            Regex(
                "^(?:transfer[eê]ncia\\s+enviada\\s+pelo\\s+pix|" +
                    "transfer[eê]ncia\\s+recebida\\s+pelo\\s+pix|" +
                    "pix\\s+enviado|pix\\s+recebido)\\s*[|:\\-–]\\s*",
                RegexOption.IGNORE_CASE,
            ),
            Regex(
                "^(?:pagamento\\s+de\\s+boleto|pagamento\\s+efetuado|pagto\\s+eletronico|compra\\s+com\\s+cart[aã]o)\\s*[|:\\-–]?\\s*",
                RegexOption.IGNORE_CASE,
            ),
            Regex("^(?:pag|mp|mercpago|ebn|dl|pg|int|ec)\\s*\\*\\s*", RegexOption.IGNORE_CASE),
        )
    private val PIX_SENT_REGEX =
        Regex("^(?:transfer[eê]ncia\\s+enviada\\s+pelo\\s+pix|pix\\s+enviado)", RegexOption.IGNORE_CASE)
    private val PIX_RECEIVED_REGEX =
        Regex("^(?:transfer[eê]ncia\\s+recebida\\s+pelo\\s+pix|pix\\s+recebido)", RegexOption.IGNORE_CASE)
    private val IFD_PREFIX_REGEX = Regex("^ifd\\s*\\*\\s*", RegexOption.IGNORE_CASE)
    private val LEADING_TERMINAL_DIGITS_REGEX = Regex("^\\d{5,}[\\s\\-_.]*")
    private val DUPLICATE_STAR_PREFIX_REGEX = Regex("^([A-Za-zÀ-ÿ0-9]{3,})\\*\\1(?:\\b|\\s|\\*)", RegexOption.IGNORE_CASE)
    private val PRESERVE_UPPER =
        setOf("PIX", "CDB", "LCI", "LCA", "IPVA", "IPTU", "SUS", "BTG", "XP", "BB", "TIM", "KFC", "BK", "IOF", "IR")
    private val LOWER_CONNECTORS = setOf("de", "da", "do", "das", "dos", "e", "em", "no", "na", "pelo", "pela", "com")

    fun cleanDisplayTitle(
        rawDescription: String,
        merchantName: String? = null,
        counterpartyName: String? = null,
        isPixIncome: Boolean = false,
    ): String {
        val raw = rawDescription.trim()
        if (raw.isBlank()) return merchantName?.trim().orEmpty()

        val suffixMatch = INSTALLMENT_SUFFIX_REGEX.find(raw)
        val installmentSuffix = suffixMatch?.groupValues?.getOrNull(1)?.let { " ($it)" }.orEmpty()
        var working = if (suffixMatch != null) raw.removeRange(suffixMatch.range).trim() else raw

        val isPixSent = PIX_SENT_REGEX.containsMatchIn(working)
        val isPixRecv = PIX_RECEIVED_REGEX.containsMatchIn(working) || isPixIncome

        // Handle explicit `Ifd*Restaurante` -> `iFood • Restaurante`
        if (IFD_PREFIX_REGEX.containsMatchIn(working)) {
            val rest = working.replace(IFD_PREFIX_REGEX, "").trim()
            val cleanedRest = smartTitleCase(rest.replace(LEADING_TERMINAL_DIGITS_REGEX, "").trim())
            return if (cleanedRest.isNotBlank()) "iFood • $cleanedRest$installmentSuffix" else "iFood$installmentSuffix"
        }

        // Collapse `Magalu*Magalu Magazi` -> `Magalu`
        val dupStar = DUPLICATE_STAR_PREFIX_REGEX.find(working)
        if (dupStar != null) {
            val brand = dupStar.groupValues[1]
            working = brand
        }

        // Strip noisy bank prefixes (`Compra no débito|`, `Transferência enviada pelo Pix|`, etc.)
        LEADING_NOISE_PREFIXES.forEach { rx ->
            working = working.replace(rx, "").trim()
        }

        // If a pipe still remains (e.g. `Banco|Loja|Ref`), pick the most descriptive segment
        if ('|' in working) {
            working =
                working
                    .split('|')
                    .map(String::trim)
                    .firstOrNull { it.isNotBlank() && !it.all(Char::isDigit) }
                    ?: working.replace('|', ' ').trim()
        }

        // Strip leading 5+ digit POS terminal / authorization codes (e.g. `59960960Josi` -> `Josi`)
        working = working.replace(LEADING_TERMINAL_DIGITS_REGEX, "").trim()

        // Prefer structured merchant/counterparty if cleaned string became empty or purely numeric
        if (working.isBlank() || working.all { it.isDigit() || it == '-' || it == '/' }) {
            working = merchantName?.takeIf(String::isNotBlank) ?: counterpartyName?.takeIf(String::isNotBlank) ?: raw
        }

        // Replace remaining `*` separators with spaces
        working = working.replace('*', ' ').replace(Regex("\\s{2,}"), " ").trim(' ', '-', '/', '.')

        val formatted = smartTitleCase(working)
        val prefixed =
            when {
                isPixSent && !formatted.startsWith("Pix", ignoreCase = true) -> "Pix • $formatted"
                isPixRecv && !formatted.startsWith("Pix", ignoreCase = true) -> "Pix • $formatted"
                else -> formatted
            }
        return "$prefixed$installmentSuffix".trim()
    }

    private fun smartTitleCase(input: String): String {
        val letters = input.filter(Char::isLetter)
        val mostlyUpper = letters.isNotEmpty() && letters.count(Char::isUpperCase) * 100 / letters.length >= 75
        if (!mostlyUpper && input.any(Char::isLowerCase)) {
            return input.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        return input
            .split(' ')
            .filter(String::isNotBlank)
            .mapIndexed { idx, word ->
                val upper = word.uppercase()
                val lower = word.lowercase()
                when {
                    upper in PRESERVE_UPPER -> upper
                    idx > 0 && lower in LOWER_CONNECTORS -> lower
                    else -> lower.replaceFirstChar { it.titlecase() }
                }
            }
            .joinToString(" ")
    }
}

/**
 * Offline Brazilian merchant intelligence for automatic categorization + safe `Outros` fallback
 * (preventing unknown transactions from being dumped into an arbitrary first category like `Ajuda`).
 */
object BrazilianMerchantBrain {
    private data class BrandRule(
        val merchantKeywords: List<String>,
        val categoryKeywords: List<String>,
    )

    private val RULES =
        listOf(
            // Farmácia & Saúde
            BrandRule(
                merchantKeywords =
                    listOf(
                        "pague menos",
                        "drogasil",
                        "droga raia",
                        "drogaria",
                        "panvel",
                        "ultrafarma",
                        "farmacia",
                        "farma",
                        "unimed",
                        "amil",
                        "sulamerica",
                        "fleury",
                        "dasa",
                        "hospital",
                        "clinica",
                        "odonto",
                        "dentista",
                        "laboratorio",
                        "sabim",
                        "sabin",
                    ),
                categoryKeywords = listOf("saude", "farmacia", "health", "medico"),
            ),
            // Delivery & Alimentação fora
            BrandRule(
                merchantKeywords =
                    listOf(
                        "ifood",
                        "ifd*",
                        "rappi",
                        "uber eats",
                        "subway",
                        "mcdonald",
                        "burger king",
                        "bobs",
                        "kfc",
                        "outback",
                        "madero",
                        "starbucks",
                        "cacau show",
                        "padaria",
                        "panificadora",
                        "lanchonete",
                        "pizzaria",
                        "churrascaria",
                        "restaurante",
                        "acai",
                        "sorveteria",
                        "cafeteria",
                        "sushi",
                        "hamburguer",
                    ),
                categoryKeywords = listOf("delivery", "lanche", "restaurante", "alimentacao", "food", "comida"),
            ),
            // Supermercado & Mercado
            BrandRule(
                merchantKeywords =
                    listOf(
                        "carrefour",
                        "assai",
                        "atacadao",
                        "pao de acucar",
                        "supermercado",
                        "mercadinho",
                        "hortifruti",
                        "sacolao",
                        "angeloni",
                        "zaffari",
                        "sams club",
                        "hipermercado",
                        "acougue",
                        "super nosso",
                        "verdemar",
                        "bistek",
                        "condor",
                        "savegnago",
                    ),
                categoryKeywords = listOf("mercado", "supermercado", "alimentacao", "grocery"),
            ),
            // Assinaturas & Digital & Academia
            BrandRule(
                merchantKeywords =
                    listOf(
                        "netflix",
                        "spotify",
                        "amazon prime",
                        "prime video",
                        "disney",
                        "hbo",
                        "globoplay",
                        "apple.com",
                        "google one",
                        "youtube",
                        "openai",
                        "chatgpt",
                        "claude",
                        "anthropic",
                        "github",
                        "notion",
                        "adobe",
                        "microsoft 365",
                        "icloud",
                        "wellhub",
                        "gympass",
                        "totalpass",
                        "smart fit",
                        "bluefit",
                        "academia",
                    ),
                categoryKeywords = listOf("assinatura", "streaming", "tecnologia", "digital", "subscription"),
            ),
            // Carro & Transporte
            BrandRule(
                merchantKeywords =
                    listOf(
                        "uber",
                        "99app",
                        "99pop",
                        "99 ",
                        "shell",
                        "ipiranga",
                        "petrobras",
                        "br mania",
                        "posto ",
                        "auto posto",
                        "combustivel",
                        "sem parar",
                        "veloe",
                        "conectcar",
                        "estacionamento",
                        "estapar",
                        "oficina",
                        "borracharia",
                        "lava jato",
                        "lavajato",
                        "detran",
                        "ipva",
                        "azul linhas",
                        "gol linhas",
                        "latam",
                    ),
                categoryKeywords = listOf("carro", "transporte", "combustivel", "uber", "transport", "auto"),
            ),
            // Moradia & Contas
            BrandRule(
                merchantKeywords =
                    listOf(
                        "aluguel",
                        "condominio",
                        "quintoandar",
                        "enel",
                        "cemig",
                        "copel",
                        "cpfl",
                        "celesc",
                        "equatorial",
                        "sabesp",
                        "sanepar",
                        "copasa",
                        "cedae",
                        "comgas",
                        "vivo",
                        "claro",
                        "tim ",
                        "fibra",
                        "iptu",
                    ),
                categoryKeywords = listOf("moradia", "casa", "aluguel", "contas", "internet", "housing", "utilities"),
            ),
            // Vestuário & Beleza
            BrandRule(
                merchantKeywords =
                    listOf(
                        "zara",
                        "renner",
                        "riachuelo",
                        "c&a",
                        "hering",
                        "centauro",
                        "nike",
                        "adidas",
                        "netshoes",
                        "shein",
                        "esmalteria",
                        "salao",
                        "barbearia",
                        "boticario",
                        "natura",
                        "sephora",
                        "arezzo",
                        "schutz",
                    ),
                categoryKeywords = listOf("vestuario", "roupa", "beleza", "compras", "shopping", "clothing"),
            ),
            // Varejo & Compras
            BrandRule(
                merchantKeywords =
                    listOf(
                        "magalu",
                        "magazine luiza",
                        "mercado livre",
                        "mercadolivre",
                        "amazon",
                        "shopee",
                        "aliexpress",
                        "americanas",
                        "casas bahia",
                        "kabum",
                        "pichau",
                        "terabyte",
                        "leroy merlin",
                        "decathlon",
                        "kalunga",
                        "petz",
                        "cobasi",
                    ),
                categoryKeywords = listOf("compras", "lazer", "casa", "vestuario", "shopping", "outros"),
            ),
            // Investimentos
            BrandRule(
                merchantKeywords =
                    listOf(
                        "tesouro direto",
                        "cdb",
                        "lci",
                        "lca",
                        "xp invest",
                        "btg pactual",
                        "nuinvest",
                        "corretora",
                        "aplicacao",
                        "caixinha",
                    ),
                categoryKeywords = listOf("investimento", "reserva", "poupanca", "investment"),
            ),
            // Educação
            BrandRule(
                merchantKeywords =
                    listOf(
                        "udemy",
                        "coursera",
                        "alura",
                        "rocketseat",
                        "escola",
                        "faculdade",
                        "universidade",
                        "livraria",
                    ),
                categoryKeywords = listOf("educacao", "curso", "estudo", "education"),
            ),
        )

    private val FALLBACK_CATEGORY_KEYWORDS = listOf("outros", "outro", "other", "geral", "diversos", "variados", "sem categoria")

    fun suggestCategoryId(
        description: String,
        merchantName: String? = null,
        categories: List<Category>,
    ): String? {
        if (categories.isEmpty()) return null
        val combined = " ${normalizeTransactionText("$description ${merchantName.orEmpty()}")} "
        for (rule in RULES) {
            val matchedMerchant = rule.merchantKeywords.any { kw -> combined.contains(normalizeTransactionText(kw)) }
            if (!matchedMerchant) continue
            for (catKw in rule.categoryKeywords) {
                val kwNorm = normalizeTransactionText(catKw)
                categories.firstOrNull { cat ->
                    val catNorm = normalizeTransactionText(cat.name)
                    catNorm == kwNorm || catNorm.contains(kwNorm)
                }?.let { return it.id }
            }
        }
        return null
    }

    /**
     * Picks a sensible generic fallback category (`Outros` / `Other` / `Geral`) instead of blindly
     * dumping unknown transactions into whichever category happens to be first (e.g. `Ajuda`).
     */
    fun pickSafeFallbackCategoryId(categories: List<Category>): String? {
        if (categories.isEmpty()) return null
        for (keyword in FALLBACK_CATEGORY_KEYWORDS) {
            categories.firstOrNull { cat ->
                val norm = normalizeTransactionText(cat.name)
                norm == keyword || norm.contains(keyword)
            }?.let { return it.id }
        }
        return categories.lastOrNull()?.id
    }
}
