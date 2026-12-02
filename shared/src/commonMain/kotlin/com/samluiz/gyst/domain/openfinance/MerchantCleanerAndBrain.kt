package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.normalizeTransactionText

/**
 * Turns noisy Brazilian Open Finance / bank statement strings (e.g.
 * `"Compra no débito|59960960Josi..."`, `"Transferência enviada pelo Pix|Ellen..."`,
 * `"Pagamento de Pix QR Code"` + `"EQUATORIAL PIAUI..."`, `"Magalu*Magalu Magazi"`)
 * into crisp, human-readable titles while keeping the original raw descriptor preserved
 * in [OpenFinanceEntityMetadata.descriptionRaw].
 */
object MerchantCleaner {
    private val INSTALLMENT_SUFFIX_REGEX = Regex("\\s*\\((\\d{1,2}/\\d{1,2})\\)\\s*$")
    private val LEADING_NOISE_PREFIXES =
        listOf(
            Regex(
                "^(?:compra\\s+no\\s+d[eé]bito|compra\\s+d[eé]bito|" +
                    "compra\\s+no\\s+cr[eé]dito|compra\\s+cart[aã]o)\\s*[|:\\-–]?\\s*",
                RegexOption.IGNORE_CASE,
            ),
            Regex(
                "^(?:transfer[eê]ncia\\s+enviada\\s+pelo\\s+pix|" +
                    "transfer[eê]ncia\\s+recebida\\s+pelo\\s+pix|" +
                    "pagamento\\s+de\\s+pix\\s+qr\\s+code|" +
                    "pagamento\\s+com\\s+pix|" +
                    "pix\\s+enviado|pix\\s+recebido)\\s*[|:\\-–]?\\s*",
                RegexOption.IGNORE_CASE,
            ),
            Regex(
                "^(?:pagamento\\s+de\\s+boleto|pagamento\\s+efetuado|" +
                    "pagto\\s+eletronico|compra\\s+com\\s+cart[aã]o)\\s*[|:\\-–]?\\s*",
                RegexOption.IGNORE_CASE,
            ),
            Regex("^(?:pag|mp|mercpago|ebn|dl|pg|int|ec)\\s*\\*\\s*", RegexOption.IGNORE_CASE),
        )
    private val PIX_SENT_REGEX =
        Regex(
            "^(?:transfer[eê]ncia\\s+enviada\\s+pelo\\s+pix|pix\\s+enviado|" +
                "pagamento\\s+com\\s+pix|pagamento\\s+de\\s+pix)",
            RegexOption.IGNORE_CASE,
        )
    private val PIX_RECEIVED_REGEX =
        Regex("^(?:transfer[eê]ncia\\s+recebida\\s+pelo\\s+pix|pix\\s+recebido)", RegexOption.IGNORE_CASE)
    private val IFD_PREFIX_REGEX = Regex("^ifd\\s*\\*\\s*", RegexOption.IGNORE_CASE)
    private val LEADING_TERMINAL_DIGITS_REGEX = Regex("^\\d{5,}[\\s\\-_.]*")
    private val DUPLICATE_STAR_PREFIX_REGEX = Regex("^([A-Za-zÀ-ÿ0-9]{3,})\\*\\1(?:\\b|\\s|\\*)", RegexOption.IGNORE_CASE)
    private val LEGAL_ENTITY_SUFFIX_REGEX =
        Regex(
            "\\s+(?:ltda\\.?|ltd\\.?|s\\.?/?a\\.?|eireli|me|epp|s/s|s\\.s\\.|" +
                "instituicao\\s+de\\s+pagamento|meios\\s+de\\s+pagamento|" +
                "servicos\\s+de\\s+pagamento|solucoes\\s+de\\s+pagamento)\\s*$",
            RegexOption.IGNORE_CASE,
        )
    private val PIX_DISPLAY_PREFIX_REGEX =
        Regex(
            "^(?:pix\\s*[•\\-:]\\s*|pagamento\\s+de\\s+conta\\s+|pagto\\s+de\\s+conta\\s+|" +
                "pagamento\\s+com\\s+qr\\s+pix\\s+|pagamento\\s+qr\\s+pix\\s+|" +
                "pagamento\\s+de\\s+pix\\s+qr\\s+code\\s+|pagamento\\s+de\\s+boleto\\s+|" +
                "pagamento\\s+com\\s+pix\\s+|pagamento\\s+efetuado\\s+)",
            RegexOption.IGNORE_CASE,
        )
    private val CANONICAL_STOP_WORDS =
        setOf(
            "ltda",
            "ltd",
            "sa",
            "eireli",
            "me",
            "epp",
            "ss",
            "distribuidora",
            "energia",
            "eletrica",
            "servicos",
            "servico",
            "rede",
            "redes",
            "nordeste",
            "norte",
            "sul",
            "brasil",
            "pagamento",
            "pagamentos",
            "pix",
            "de",
            "da",
            "do",
            "das",
            "dos",
            "e",
        )
    private val CANONICAL_UTILITY_ROOTS =
        setOf(
            "equatorial",
            "enel",
            "cemig",
            "copel",
            "cpfl",
            "celesc",
            "neoenergia",
            "energisa",
            "sabesp",
            "sanepar",
            "copasa",
            "cedae",
            "agespisa",
            "embasa",
            "cagece",
            "compesa",
            "cosanpa",
            "comgas",
            "brisanet",
        )
    private val GENERIC_PLACEHOLDERS =
        setOf(
            "pagamento",
            "pagamento de pix",
            "pagamento de pix qr code",
            "pix qr code",
            "qr code",
            "pix",
            "pix enviado",
            "pix recebido",
            "pagamento de boleto",
            "boleto",
            "compra no debito",
            "compra no credito",
            "transferencia",
            "transferencia enviada",
            "transferencia recebida",
            "pagamento efetuado",
        )
    private val PRESERVE_UPPER =
        setOf("PIX", "CDB", "LCI", "LCA", "IPVA", "IPTU", "SUS", "BTG", "XP", "BB", "TIM", "KFC", "BK", "IOF", "IR", "QR")
    private val LOWER_CONNECTORS = setOf("de", "da", "do", "das", "dos", "e", "em", "no", "na", "pelo", "pela", "com")

    fun cleanDisplayTitle(
        rawDescription: String,
        merchantName: String? = null,
        counterpartyName: String? = null,
        isPixIncome: Boolean = false,
        merchantBusinessName: String? = null,
    ): String {
        val raw = rawDescription.trim()
        val structuredCandidate =
            listOf(merchantName, counterpartyName, merchantBusinessName)
                .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotBlank) }
        if (raw.isBlank()) return structuredCandidate?.let(::stripLegalSuffixes)?.let(::smartTitleCase).orEmpty()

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
            working = dupStar.groupValues[1]
        }

        // Strip noisy bank prefixes (`Compra no débito|`, `Pix enviado `, `Pagamento de Pix QR Code`, etc.)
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
        working = working.replace('*', ' ').replace(Regex("\\s{2,}"), " ").trim(' ', '-', '/', '.')

        // Promote structured merchant / counterparty when bank description is empty, numeric, or generic
        val normalizedWorking = normalizeTransactionText(working)
        val isGenericOrEmpty =
            working.isBlank() ||
                working.all { it.isDigit() || it == '-' || it == '/' } ||
                normalizedWorking in GENERIC_PLACEHOLDERS ||
                normalizedWorking.startsWith("qr code")
        if (isGenericOrEmpty && structuredCandidate != null) {
            working = structuredCandidate
        } else if (working.isBlank()) {
            working = raw
        }

        working = stripLegalSuffixes(working)
        val formatted = smartTitleCase(working)
        val hasMerchantIdentity = structuredCandidate != null && isGenericOrEmpty
        val prefixed =
            when {
                hasMerchantIdentity -> formatted
                isPixSent && !formatted.startsWith("Pix", ignoreCase = true) -> "Pix • $formatted"
                isPixRecv && !formatted.startsWith("Pix", ignoreCase = true) -> "Pix • $formatted"
                else -> formatted
            }
        return "$prefixed$installmentSuffix".trim()
    }

    /**
     * Produces a stable canonical merchant key so regional or legal-suffix variants of the same
     * recurring biller (e.g. `"Equatorial Piaui Distribuidora de Energia"` vs `"Equatorial Piaui"`,
     * or `"Client Co Servicos de Rede Nordeste S.A."` vs `"Client Co Servicos de Rede"`) unify into
     * a single key instead of spawning duplicate subscriptions.
     */
    fun canonicalMerchantKey(raw: String): String {
        var stripped =
            raw
                .trim()
                .replace(INSTALLMENT_SUFFIX_REGEX, "")
                .replace(PIX_DISPLAY_PREFIX_REGEX, "")
        LEADING_NOISE_PREFIXES.forEach { rx ->
            stripped = stripped.replace(rx, "").trim()
        }
        val withoutPrefix = stripLegalSuffixes(stripped)
        val norm = normalizeTransactionText(withoutPrefix)
        if (norm.isBlank()) return ""
        val tokens =
            norm
                .split(' ', '-', '/', '*', '.', '|')
                .map(String::trim)
                .filter { it.length >= 2 && it !in CANONICAL_STOP_WORDS && !it.all(Char::isDigit) }
        tokens.firstOrNull { it in CANONICAL_UTILITY_ROOTS }?.let { return it }
        return when {
            tokens.isEmpty() -> norm
            tokens.size == 1 -> tokens.first()
            else -> tokens.take(2).joinToString(" ")
        }
    }

    private fun stripLegalSuffixes(input: String): String {
        var result = input.trim()
        repeat(2) {
            val trimmed = result.replace(LEGAL_ENTITY_SUFFIX_REGEX, "").trim(' ', '-', ',', '.')
            if (trimmed.isNotBlank() && trimmed != result) {
                result = trimmed
            }
        }
        return result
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
 * Offline Brazilian merchant, IBGE CNAE, and Open Finance category intelligence for automatic
 * categorization, essential recurring bill detection, and safe `Outros` fallback.
 */
object BrazilianMerchantBrain {
    private data class BrandRule(
        val merchantKeywords: List<String>,
        val categoryKeywords: List<String>,
    )

    private data class CnaePrefixRule(
        val prefixes: List<String>,
        val categoryKeywords: List<String>,
    )

    private data class MccRule(
        val codes: Set<Int>,
        val categoryKeywords: List<String>,
    )

    private val MCC_RULES =
        listOf(
            // ISO 18245 Merchant Category Codes (authoritative card network classification)
            MccRule(
                codes = setOf(742, 5995),
                categoryKeywords = listOf("pets", "pet", "veterinario", "animais"),
            ),
            MccRule(
                codes = setOf(5912, 8011, 8021, 8031, 8041, 8042, 8043, 8049, 8050, 8062, 8071, 8099),
                categoryKeywords = listOf("saude", "farmacia", "medico", "health", "healthcare", "pharmacy"),
            ),
            MccRule(
                codes = setOf(5300, 5411, 5422, 5441, 5451),
                categoryKeywords = listOf("mercado", "supermercado", "groceries", "grocery", "alimentacao"),
            ),
            MccRule(
                codes = setOf(5462, 5499, 5811, 5812, 5813, 5814),
                categoryKeywords = listOf("alimentacao", "comida", "delivery", "restaurante", "lanche", "food", "dining"),
            ),
            MccRule(
                codes =
                    setOf(
                        4111, 4112, 4121, 4131, 4784, 5013, 5511, 5521, 5531, 5532, 5533,
                        5541, 5542, 7512, 7523, 7531, 7534, 7535, 7538, 7542,
                    ),
                categoryKeywords = listOf("transporte", "carro", "combustivel", "uber", "transport", "auto"),
            ),
            MccRule(
                codes =
                    setOf(
                        5611, 5621, 5631, 5641, 5651, 5655, 5661, 5681, 5691, 5697, 5698, 5699,
                        5944, 5977, 7230, 7298,
                    ),
                categoryKeywords = listOf("vestuario", "roupa", "roupas", "beleza", "moda", "clothing", "fashion", "beauty", "compras"),
            ),
            MccRule(
                codes = setOf(5942, 5943, 8211, 8220, 8241, 8244, 8249, 8299),
                categoryKeywords = listOf("educacao", "curso", "cursos", "estudo", "education"),
            ),
            MccRule(
                codes =
                    setOf(
                        4511, 4722, 7011, 7832, 7922, 7929, 7932, 7933, 7941, 7991, 7992, 7994, 7996, 7998, 7999,
                    ),
                categoryKeywords = listOf("lazer", "entretenimento", "viagem", "leisure", "entertainment", "travel"),
            ),
            MccRule(
                codes = setOf(4812, 4814, 4816, 4899, 5734, 5815, 5816, 5817, 5818, 5968, 7997),
                categoryKeywords = listOf("assinaturas", "assinatura", "streaming", "subscriptions", "subscription"),
            ),
            MccRule(
                codes =
                    setOf(
                        1711, 1731, 1740, 1750, 1761, 1771, 1799, 4900, 5200, 5211, 5231, 5251, 5261,
                        5712, 5713, 5714, 5718, 5719, 5722, 5983, 6513,
                    ),
                categoryKeywords = listOf("moradia", "casa", "aluguel", "housing", "home", "utilities"),
            ),
            MccRule(
                codes =
                    setOf(
                        5045, 5310, 5311, 5331, 5399, 5732, 5733, 5941, 5945, 5946, 5947, 5948, 5949,
                        5963, 5964, 5965, 5969, 5992, 5999,
                    ),
                categoryKeywords = listOf("compras", "shopping", "varejo"),
            ),
        )

    private val RULES =
        listOf(
            // Moradia, Aluguel & Contas Essenciais (high precision: match before generic rules)
            BrandRule(
                merchantKeywords =
                    listOf(
                        "aluguel",
                        "condominio",
                        "quintoandar",
                        "imoveis",
                        "imobiliaria",
                        "corretora de imoveis",
                        "administradora de imoveis",
                        "imoveis",
                        "quintoandar",
                        " enel ",
                        "cemig",
                        "copel",
                        "cpfl",
                        "celesc",
                        "equatorial",
                        "neoenergia",
                        "energisa",
                        "coelba",
                        "celpe",
                        "cosern",
                        "elektro",
                        "light servicos",
                        "distribuidora de energia",
                        "energia eletrica",
                        "assinatura de energia",
                        "sabesp",
                        "sanepar",
                        "copasa",
                        "cedae",
                        "agespisa",
                        "embasa",
                        "cagece",
                        "compesa",
                        "cosanpa",
                        "casan",
                        "corsan",
                        "saneamento",
                        "aguas de",
                        "aguas do",
                        "comgas",
                        "gas natural",
                        "gas de cozinha",
                        "distribuidora de gas",
                        "botijao",
                        "ultragaz",
                        "supergasbras",
                        "liquigas",
                        "nacional gas",
                        "copagaz",
                        "vivo fibra",
                        "claro resid",
                        "tim fibra",
                        "oi fibra",
                        "brisanet",
                        "desktop internet",
                        "fibra optica",
                        "servicos de rede",
                        "banda larga",
                        "provedor de internet",
                        "starlink",
                        " nio ",
                        "iptu",
                        "leroy merlin",
                        "telhanorte",
                        "ferreira costa",
                        "tendtudo",
                        "materiais de construcao",
                        "construcao",
                        "ferragens",
                        "madeireira",
                        "vidracaria",
                        "marcenaria",
                        "colchoes",
                        "ortobom",
                        "tok stok",
                        "tokstok",
                        "mobly",
                        "madeiramadeira",
                        "utilidades domesticas",
                    ),
                categoryKeywords = listOf("moradia", "casa", "aluguel", "contas", "internet", "housing", "utilities"),
            ),
            // Pets & Veterinária (before Saúde so "clinica veterinaria" hits Pets)
            BrandRule(
                merchantKeywords =
                    listOf(
                        "petz",
                        "cobasi",
                        "petlove",
                        "pet shop",
                        "petshop",
                        "veterinar",
                        "clinica vet",
                        "racao",
                        "racoes",
                        "animais e cia",
                        "mascotes",
                        "maisqpet",
                        "agro center",
                        "agropecuaria",
                        "banho e tosa",
                    ),
                categoryKeywords = listOf("pets", "pet", "veterinario", "animais", "compras"),
            ),
            // Farmácia & Saúde
            BrandRule(
                merchantKeywords =
                    listOf(
                        "pague menos",
                        "drogasil",
                        "droga raia",
                        "drogaraia",
                        "drogaria",
                        "panvel",
                        "ultrafarma",
                        "drogarias pacheco",
                        "pacheco",
                        "extrafarma",
                        "nissei",
                        "venancio",
                        "onofre",
                        "drogacenter",
                        "farmacia",
                        "farma",
                        "unimed",
                        " amil ",
                        "sulamerica",
                        "hapvida",
                        "notredame",
                        "bradesco saude",
                        "porto saude",
                        "fleury",
                        " dasa ",
                        "hospital",
                        "clinica",
                        "odonto",
                        "dentista",
                        "laboratorio",
                        "analises clinicas",
                        "med unique",
                        "sabin",
                        " otica",
                        "psicolog",
                        "fisioterap",
                        "nutricion",
                        "dermatolog",
                        "oftalmo",
                        "ortoped",
                        "cardiolog",
                        "ginecolog",
                        "pediatr",
                        "diagnostico",
                        "vacina",
                    ),
                categoryKeywords = listOf("saude", "farmacia", "health", "medico", "pharmacy"),
            ),
            // Gaming, Entretenimento & Lazer (before Assinaturas so Xbox/Steam hit Gaming/Lazer)
            BrandRule(
                merchantKeywords =
                    listOf(
                        "xbox",
                        "playstation",
                        " psn ",
                        "steam",
                        "nintendo",
                        "epic games",
                        "riot games",
                        "nuuvem",
                        "blizzard",
                        "battle net",
                        "ubisoft",
                        "roblox",
                        "twitch",
                        "cinema",
                        "cinemark",
                        "kinoplex",
                        " uci ",
                        " cine ",
                        "eventim",
                        "sympla",
                        "ingresso",
                        "ticketmaster",
                        "teatro",
                        "beach club",
                        "toy park",
                        "boliche",
                        "hotel",
                        "hotelaria",
                        "pousada",
                        "resort",
                        "airbnb",
                        "booking",
                        "decolar",
                        "hurb",
                    ),
                categoryKeywords = listOf("gaming", "jogos", "games", "lazer", "entretenimento", "viagem", "leisure", "entertainment"),
            ),
            // Delivery & Alimentação fora (before Assinaturas so aiqfome hits Alimentação, not Software)
            BrandRule(
                merchantKeywords =
                    listOf(
                        "ifood",
                        " ifd ",
                        "aiqfome",
                        "rappi",
                        "uber eats",
                        "99food",
                        "ze delivery",
                        "anota ai",
                        "subway",
                        "mcdonald",
                        "arcos dourados",
                        "burger king",
                        " zamp ",
                        " bobs ",
                        "bob s",
                        " kfc ",
                        "outback",
                        "madero",
                        "giraffas",
                        "habibs",
                        "domino",
                        "pizza hut",
                        "popeyes",
                        "spoleto",
                        "coco bambu",
                        "china in box",
                        "starbucks",
                        "cacau show",
                        "kopenhagen",
                        "dengo",
                        "bacio di latte",
                        "chiquinho",
                        "padaria",
                        "panificadora",
                        "panificacao",
                        "lanchonete",
                        "pizzaria",
                        "pizza",
                        "churrascaria",
                        "restaurante",
                        "bar e rest",
                        "acai",
                        "sorveteria",
                        "sorvete",
                        "gelato",
                        "gelatos",
                        "cuordicrema",
                        "cafeteria",
                        "cafepub",
                        " cafe ",
                        "coffee",
                        "sushi",
                        "temaki",
                        "yakisoba",
                        "hamburguer",
                        "hamburgueria",
                        "burger",
                        "pastel",
                        "pastelao",
                        "esfiha",
                        "shawarma",
                        "tapioca",
                        "doceria",
                        "confeitaria",
                        "bomboniere",
                        "chocolat",
                        "bistro",
                        "grill",
                        "steakhouse",
                        "espetinho",
                        "boteco",
                        " pub ",
                        "gastronomia",
                        "salgados",
                        "cantina",
                        "trattoria",
                        "alimentos",
                    ),
                categoryKeywords = listOf("alimentacao", "comida", "delivery", "lanche", "restaurante", "food", "dining"),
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
                        " superm ",
                        "superm ",
                        "mercadinho",
                        "minimercado",
                        "mercearia",
                        "hortifruti",
                        "frutaria",
                        "sacolao",
                        "angeloni",
                        "zaffari",
                        "sams club",
                        "hipermercado",
                        "acougue",
                        "frigorifico",
                        "peixaria",
                        "super nosso",
                        "verdemar",
                        "bistek",
                        "condor",
                        "savegnago",
                        "mateus super",
                        "mix mateus",
                        "atacarejo",
                        "convenienc",
                        "conveniencia",
                        "kitanda",
                        "quitanda",
                        "avistao",
                    ),
                categoryKeywords = listOf("mercado", "supermercado", "groceries", "grocery", "alimentacao"),
            ),
            // Carro & Transporte
            BrandRule(
                merchantKeywords =
                    listOf(
                        "uber",
                        "99app",
                        "99pop",
                        "99 tecnologia",
                        " 99 ",
                        "indrive",
                        "cabify",
                        "blablacar",
                        "shell",
                        "ipiranga",
                        "petrobras",
                        "br mania",
                        " posto ",
                        " auto posto",
                        "combustivel",
                        "combustiveis",
                        "sem parar",
                        "veloe",
                        "conectcar",
                        "taggy",
                        "estacionamento",
                        "estapar",
                        "easy park",
                        "pedagio",
                        "oficina",
                        "borracharia",
                        "lava jato",
                        "lavajato",
                        "auto pecas",
                        "autopecas",
                        "auto center",
                        "autocenter",
                        "mecanica",
                        "funilaria",
                        "pneus",
                        "moto pecas",
                        "motopecas",
                        "casa do motorista",
                        "casadomotorista",
                        "detran",
                        "departamento estadual de transito",
                        "ipva",
                        "azul linhas",
                        "gol linhas",
                        "voegol",
                        "latam",
                        "clickbus",
                        "buser",
                        "rodoviaria",
                        "localiza",
                        "movida",
                        "unidas",
                        "bilhete unico",
                    ),
                categoryKeywords = listOf("transporte", "carro", "combustivel", "uber", "transport", "auto"),
            ),
            // Assinaturas, Telecom & Academia (before Compras so Amazon Prime/AWS hit Assinaturas)
            BrandRule(
                merchantKeywords =
                    listOf(
                        "netflix",
                        "spotify",
                        "deezer",
                        "tidal",
                        "amazon prime",
                        "prime video",
                        "amazon aws",
                        " aws ",
                        "disney",
                        " hbo ",
                        "globoplay",
                        "paramount",
                        "crunchyroll",
                        "telecine",
                        "premiere",
                        " mubi ",
                        "apple.com",
                        "apple com",
                        "icloud",
                        "google one",
                        "google play",
                        "google storage",
                        "googlebrasilpagamentos",
                        "youtube",
                        "openai",
                        "chatgpt",
                        "claude",
                        "anthropic",
                        "github",
                        "notion",
                        "adobe",
                        "figma",
                        "canva",
                        "vercel",
                        "railway",
                        "digitalocean",
                        "cloudflare",
                        "dropbox",
                        "1password",
                        "duolingo",
                        "microsoft 365",
                        "microsoft subscription",
                        "microsoft",
                        "melimais",
                        " meli ",
                        "meli mais",
                        "wellhub",
                        "gympass",
                        "totalpass",
                        "smart fit",
                        "bluefit",
                        "selfit",
                        "academia",
                        "crossfit",
                        "pilates",
                        "claro pgto",
                        "fatura claro",
                        "claro movel",
                        "claro s a",
                        " claro ",
                        "vivo movel",
                        "vivo controle",
                        "vivo pos",
                        "fatura vivo",
                        " vivo ",
                        "tim controle",
                        "tim pos",
                        "fatura tim",
                        " tim ",
                    ),
                categoryKeywords = listOf("assinatura", "assinaturas", "streaming", "tecnologia", "digital", "subscription"),
            ),
            // Educação & Livros
            BrandRule(
                merchantKeywords =
                    listOf(
                        "udemy",
                        "coursera",
                        "alura",
                        "rocketseat",
                        "descomplica",
                        "estrategia",
                        "gran cursos",
                        "uninter",
                        "ser educacional",
                        "estacio",
                        "anhanguera",
                        " unip ",
                        "unopar",
                        "senac",
                        "senai",
                        "wizard",
                        " fisk ",
                        "cultura inglesa",
                        " ccaa ",
                        "cambly",
                        "escola",
                        "colegio",
                        "faculdade",
                        "universidade",
                        "educacional",
                        "livraria",
                        "papelaria",
                        "kalunga",
                        "saraiva",
                    ),
                categoryKeywords = listOf("educacao", "curso", "estudo", "education", "lazer"),
            ),
            // Vestuário, Calçados & Beleza
            BrandRule(
                merchantKeywords =
                    listOf(
                        " zara ",
                        "renner",
                        "riachuelo",
                        " c a ",
                        " cea ",
                        "cea pay",
                        "youcom",
                        "hering",
                        "marisa",
                        "pernambucanas",
                        "torra",
                        "shoulder",
                        "farm rio",
                        "animale",
                        "amaro",
                        "dafiti",
                        "zattini",
                        "shein",
                        "nike",
                        "adidas",
                        "puma",
                        " vans ",
                        "converse",
                        "arezzo",
                        "schutz",
                        "melissa",
                        "havaianas",
                        "sneaker",
                        "sneakers",
                        "calcados",
                        "sapataria",
                        "esmalteria",
                        "salao",
                        "barbearia",
                        "cabeleireir",
                        "estetica",
                        "boticario",
                        "oboticari",
                        "natura",
                        "eudora",
                        "quem disse",
                        "sephora",
                        "epoca cosmeticos",
                        "beleza na web",
                        " make ",
                        "maquiagem",
                        "perfumaria",
                        "cosmeticos",
                        "produtos de beleza",
                        "bijouteria",
                        "bijuteria",
                        "joalheria",
                        "joias",
                        " prata ",
                        "acessorio",
                        "acessorios",
                        "boutique",
                        "closet",
                        " moda ",
                        "roupas",
                        "confecc",
                        "lingerie",
                    ),
                categoryKeywords = listOf("vestuario", "roupa", "roupas", "beleza", "moda", "clothing", "fashion", "beauty", "compras"),
            ),
            // Varejo, E-commerce & Compras
            BrandRule(
                merchantKeywords =
                    listOf(
                        "magalu",
                        "magalupay",
                        "magazine luiza",
                        "mercado livre",
                        "mercadolivre",
                        "amazon",
                        "shopee",
                        "aliexpress",
                        " temu ",
                        "americanas",
                        "casas bahia",
                        "ponto frio",
                        "fast shop",
                        "kabum",
                        "pichau",
                        "terabyte",
                        "centauro",
                        "netshoes",
                        "decathlon",
                        "esportes",
                        "esporte",
                        "havan",
                        "ri happy",
                        "pbkids",
                        "lojinha",
                        "lojao",
                        "presentes",
                        "eletronicos",
                        "celular",
                        "informatica",
                        "daiso",
                        "miniso",
                    ),
                categoryKeywords = listOf("compras", "shopping", "varejo", "lazer", "casa"),
            ),
            // Investimentos
            BrandRule(
                merchantKeywords =
                    listOf(
                        "tesouro direto",
                        " cdb ",
                        " lci ",
                        " lca ",
                        "xp invest",
                        "btg pactual",
                        "nuinvest",
                        "corretora de valores",
                        "aplicacao",
                        "caixinha",
                    ),
                categoryKeywords = listOf("investimento", "reserva", "poupanca", "investment"),
            ),
        )

    /**
     * Official Brazilian IBGE CNAE prefix classification (used when Pluggy supplies `merchant.cnae`,
     * e.g. `3514000` Electricity -> Moradia, `6821801` Real Estate -> Moradia, `4772500` Cosmetics -> Vestuário).
     */
    private val CNAE_PREFIX_RULES =
        listOf(
            // Energia elétrica, gás, água, saneamento, imobiliárias, condomínios, obras e utilidades domésticas
            CnaePrefixRule(
                prefixes =
                    listOf(
                        "35",
                        "36",
                        "37",
                        "68",
                        "8112",
                        "4321",
                        "4322",
                        "4329",
                        "4330",
                        "4741",
                        "4742",
                        "4743",
                        "4744",
                        "4755",
                        "4759",
                    ),
                categoryKeywords = listOf("moradia", "casa", "aluguel", "contas", "housing", "utilities"),
            ),
            // Veterinária & Pet
            CnaePrefixRule(
                prefixes = listOf("75"),
                categoryKeywords = listOf("pets", "pet", "veterinario", "animais"),
            ),
            // Farmácias, hospitais, clínicas, odontologia, laboratórios
            CnaePrefixRule(
                prefixes = listOf("4771", "86"),
                categoryKeywords = listOf("saude", "farmacia", "health", "medico", "pharmacy"),
            ),
            // Cosméticos, perfumaria, lojas de departamento, vestuário, calçados, salões/esmalterias
            CnaePrefixRule(
                prefixes = listOf("4772", "4781", "4782", "4713", "9602"),
                categoryKeywords = listOf("vestuario", "roupa", "beleza", "clothing", "fashion", "compras"),
            ),
            // Restaurantes, lanchonetes, bares, delivery, padarias, bebidas e alimentos preparados
            CnaePrefixRule(
                prefixes = listOf("56", "4721", "4723", "4729"),
                categoryKeywords = listOf("alimentacao", "comida", "delivery", "lanche", "restaurante", "food", "mercado"),
            ),
            // Supermercados, minimercados, hortifruti, açougues
            CnaePrefixRule(
                prefixes = listOf("4711", "4712", "4722", "4724"),
                categoryKeywords = listOf("mercado", "supermercado", "groceries", "grocery", "alimentacao"),
            ),
            // Combustíveis, oficinas, autopeças, estacionamento, transporte, DETRAN
            CnaePrefixRule(
                prefixes = listOf("4731", "4520", "4530", "4921", "4923", "5223", "8424"),
                categoryKeywords = listOf("transporte", "carro", "combustivel", "transport", "auto"),
            ),
            // Hotéis, pousadas, entretenimento, parques, esportes e lazer
            CnaePrefixRule(
                prefixes = listOf("5510", "5590", "9001", "9311", "9319", "9321", "9329"),
                categoryKeywords = listOf("lazer", "entretenimento", "viagem", "leisure", "entertainment"),
            ),
            // Telecomunicações, software, streaming, academias
            CnaePrefixRule(
                prefixes = listOf("61", "62", "63", "59", "9313"),
                categoryKeywords = listOf("assinatura", "assinaturas", "streaming", "tecnologia", "internet", "subscription"),
            ),
            // Educação
            CnaePrefixRule(
                prefixes = listOf("85"),
                categoryKeywords = listOf("educacao", "curso", "estudo", "education"),
            ),
            // Eletrônicos, eletrodomésticos, móveis, artigos esportivos/recreativos, varejo especializado
            CnaePrefixRule(
                prefixes =
                    listOf(
                        "4751",
                        "4752",
                        "4753",
                        "4754",
                        "4757",
                        "4761",
                        "4762",
                        "4763",
                        "4783",
                        "4784",
                        "4785",
                        "4789",
                    ),
                categoryKeywords = listOf("compras", "shopping", "lazer", "casa"),
            ),
        )

    private val ESSENTIAL_RECURRING_CNAE_PREFIXES = listOf("35", "36", "37", "68", "8112")
    private val ESSENTIAL_RECURRING_PROVIDER_CATEGORIES =
        setOf("electricity", "water", "utilities", "rent", "internet")
    private val FUEL_MERCHANT_KEYWORDS =
        listOf(
            " posto ",
            " auto posto",
            "combustivel",
            "gasolina",
            "shell",
            "ipiranga",
            "petrobras",
            "br mania",
        )
    private val ESSENTIAL_RECURRING_KEYWORDS =
        listOf(
            "aluguel",
            "condominio",
            "imoveis",
            "imobiliaria",
            "corretora de imoveis",
            "administradora de imoveis",
            "equatorial",
            "enel",
            "cemig",
            "copel",
            "cpfl",
            "celesc",
            "neoenergia",
            "energisa",
            "distribuidora de energia",
            "sabesp",
            "sanepar",
            "copasa",
            "cedae",
            "agespisa",
            "embasa",
            "cagece",
            "saneamento",
            "aguas de",
            "aguas do",
            "comgas",
            "gas natural",
            "vivo fibra",
            "vivo movel",
            "vivo controle",
            "vivo pos",
            "fatura vivo",
            "claro resid",
            "claro pgto",
            "fatura claro",
            "tim fibra",
            "tim controle",
            "tim pos",
            "fatura tim",
            "oi fibra",
            "brisanet",
            "fibra optica",
            "servicos de rede",
            "banda larga",
            "provedor de internet",
            "telefonia",
        )

    private val FALLBACK_CATEGORY_KEYWORDS = listOf("outros", "outro", "other", "geral", "diversos", "variados", "sem categoria")

    fun suggestCategoryId(
        description: String,
        merchantName: String? = null,
        categories: List<Category>,
        businessName: String? = null,
        counterpartyName: String? = null,
    ): String? {
        if (categories.isEmpty()) return null
        val combined =
            " ${normalizeTransactionText(
                "$description ${merchantName.orEmpty()} ${businessName.orEmpty()} ${counterpartyName.orEmpty()}",
            )} "
        for (rule in RULES) {
            val matchedMerchant = rule.merchantKeywords.any { kw -> matchesKeyword(combined, kw) }
            if (!matchedMerchant) continue
            matchCategoryKeywords(rule.categoryKeywords, categories)?.let { return it }
        }
        return null
    }

    fun isFuelMerchant(
        description: String,
        businessName: String? = null,
        counterpartyName: String? = null,
        cnae: String? = null,
    ): Boolean {
        val digits = cnae?.filter(Char::isDigit).orEmpty()
        if (digits.startsWith("4731")) return true
        val combined =
            " ${normalizeTransactionText("$description ${businessName.orEmpty()} ${counterpartyName.orEmpty()}")} "
        return FUEL_MERCHANT_KEYWORDS.any { kw -> matchesKeyword(combined, kw) }
    }

    fun suggestCategoryByCnae(
        cnae: String?,
        categories: List<Category>,
    ): String? {
        val digits = cnae?.filter(Char::isDigit)?.takeIf { it.length >= 2 } ?: return null
        if (categories.isEmpty()) return null
        for (rule in CNAE_PREFIX_RULES) {
            if (rule.prefixes.any { digits.startsWith(it) }) {
                matchCategoryKeywords(rule.categoryKeywords, categories)?.let { return it }
            }
        }
        return null
    }

    fun suggestCategoryByMcc(
        mcc: Int?,
        categories: List<Category>,
    ): String? {
        val code = mcc?.takeIf { it > 0 } ?: return null
        if (categories.isEmpty()) return null
        for (rule in MCC_RULES) {
            if (code in rule.codes) {
                matchCategoryKeywords(rule.categoryKeywords, categories)?.let { return it }
            }
        }
        return null
    }

    /**
     * Unified 4-layer automatic classifier:
     * 1. High-precision Brazilian brand rules
     * 2. Official IBGE CNAE (Pix/bank merchants)
     * 3. Official ISO 18245 card network MCC (`creditCardMetadata.payeeMCC`)
     * 4. Open Finance provider category fallback
     */
    fun resolveBestCategoryId(
        description: String,
        merchantName: String?,
        businessName: String?,
        counterpartyName: String?,
        cnae: String?,
        providerCategory: String?,
        categories: List<Category>,
        payeeMcc: Int? = null,
    ): String? =
        suggestCategoryId(
            description = description,
            merchantName = merchantName,
            categories = categories,
            businessName = businessName,
            counterpartyName = counterpartyName,
        )
            ?: suggestCategoryByCnae(cnae = cnae, categories = categories)
            ?: suggestCategoryByMcc(mcc = payeeMcc, categories = categories)
            ?: OpenFinanceTransactionMapper.matchProviderCategory(providerCategory = providerCategory, categories = categories)

    /**
     * Returns true when a bank transaction represents an essential recurring monthly household bill
     * (rent/real estate, electricity, water, sanitation, gas, condo fee, home internet) so it can
     * be projected automatically even on the first synced cycle or with seasonal amount swings.
     */
    fun isEssentialRecurringBill(
        description: String,
        businessName: String? = null,
        counterpartyName: String? = null,
        cnae: String? = null,
        providerCategory: String? = null,
    ): Boolean {
        if (isFuelMerchant(description, businessName, counterpartyName, cnae)) return false
        val digits = cnae?.filter(Char::isDigit).orEmpty()
        if (digits.length >= 2 && ESSENTIAL_RECURRING_CNAE_PREFIXES.any { digits.startsWith(it) }) return true
        val normProvider = normalizeTransactionText(providerCategory.orEmpty())
        if (normProvider.isNotBlank() && ESSENTIAL_RECURRING_PROVIDER_CATEGORIES.any { normProvider.contains(it) }) return true
        val combined =
            " ${normalizeTransactionText("$description ${businessName.orEmpty()} ${counterpartyName.orEmpty()}")} "
        return ESSENTIAL_RECURRING_KEYWORDS.any { kw -> matchesKeyword(combined, kw) }
    }

    private fun matchesKeyword(
        combinedWithSpaces: String,
        keyword: String,
    ): Boolean {
        val normKw = normalizeTransactionText(keyword)
        if (normKw.isBlank()) return false
        val pattern =
            buildString {
                if (keyword.startsWith(' ')) append(' ')
                append(normKw)
                if (keyword.endsWith(' ')) append(' ')
            }
        return combinedWithSpaces.contains(pattern)
    }

    fun hasDedicatedFallbackCategory(categories: List<Category>): Boolean =
        categories.any { cat ->
            val norm = normalizeTransactionText(cat.name)
            FALLBACK_CATEGORY_KEYWORDS.any { kw -> norm == kw || norm.contains(kw) }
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

    private fun matchCategoryKeywords(
        keywords: List<String>,
        categories: List<Category>,
    ): String? {
        for (catKw in keywords) {
            val kwNorm = normalizeTransactionText(catKw)
            categories.firstOrNull { cat ->
                val catNorm = normalizeTransactionText(cat.name)
                catNorm == kwNorm || catNorm.contains(kwNorm)
            }?.let { return it.id }
        }
        return null
    }
}
