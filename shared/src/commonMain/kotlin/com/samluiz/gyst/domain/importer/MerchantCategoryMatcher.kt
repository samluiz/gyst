package com.samluiz.gyst.domain.importer

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.inferExpenseCategory
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.openfinance.BrazilianMerchantBrain

/**
 * Matches a transaction description to a category using past user-categorized expenses first,
 * then falls back to deterministic keyword inference.
 *
 * Excludes generic fallback categories (`Outros` / `Other`) from learned history so changing even
 * one transaction out of `Outros` immediately teaches future imports, with ties broken by recency.
 */
class MerchantCategoryMatcher(
    recentExpenses: List<Expense>,
    private val categories: List<Category>,
) {
    private val validCategoryIds = categories.mapTo(mutableSetOf(), Category::id)
    private val fallbackCategoryId =
        if (BrazilianMerchantBrain.hasDedicatedFallbackCategory(categories)) {
            BrazilianMerchantBrain.pickSafeFallbackCategoryId(categories)
        } else {
            null
        }
    private val exactHistory: Map<String, String>
    private val tokenHistory: List<Pair<Set<String>, String>>

    init {
        val grouped =
            recentExpenses
                .filter { it.categoryId in validCategoryIds && it.categoryId != fallbackCategoryId }
                .mapNotNull { expense ->
                    val desc = expense.displayDescription()?.let(::normalizeTransactionText)
                    if (desc.isNullOrBlank()) null else Triple(desc, expense.categoryId, expense.occurredAt)
                }
        exactHistory =
            grouped
                .groupBy({ it.first })
                .mapValues { (_, entries) ->
                    entries
                        .groupBy { it.second }
                        .entries
                        .maxWith(
                            compareBy<Map.Entry<String, List<Triple<String, String, kotlinx.datetime.LocalDate>>>> {
                                it.value.size
                            }.thenBy { entry -> entry.value.maxOf { it.third } },
                        )
                        .key
                }
        tokenHistory =
            exactHistory.entries.mapNotNull { (desc, catId) ->
                val tokens = significantTokens(desc)
                if (tokens.isEmpty()) null else tokens to catId
            }
    }

    /** Matches strictly against non-fallback user history (no generic keyword inference). */
    fun matchLearnedCategoryId(description: String?): String? {
        val normalized = description?.let(::normalizeTransactionText).orEmpty()
        if (normalized.isBlank()) return null
        exactHistory[normalized]?.let { return it }
        val queryTokens = significantTokens(normalized)
        if (queryTokens.isEmpty()) return null
        return tokenHistory
            .map { (tokens, categoryId) ->
                val overlap = queryTokens.intersect(tokens).size
                Triple(overlap, tokens.size, categoryId)
            }
            .filter { (overlap, size, _) -> overlap >= 2 || (overlap == 1 && size == 1) }
            .maxByOrNull { it.first }
            ?.third
    }

    fun matchCategoryId(
        description: String?,
        supportingText: String? = null,
        suggestedName: String? = null,
    ): String? {
        matchLearnedCategoryId(description)?.let { return it }
        return inferExpenseCategory(
            categories = categories,
            suggestedName = suggestedName,
            description = description,
            supportingText = supportingText,
        )?.id
    }

    private fun significantTokens(normalized: String): Set<String> =
        normalized
            .split(' ')
            .filter { it.length >= 3 && it !in STOP_WORDS && !it.all(Char::isDigit) }
            .toSet()

    private companion object {
        val STOP_WORDS =
            setOf(
                "pix",
                "compra",
                "pagamento",
                "pagto",
                "debito",
                "credito",
                "cartao",
                "transferencia",
                "enviado",
                "recebido",
                "para",
                "com",
                "dos",
                "das",
                "ltda",
                "eireli",
                "sa",
            )
    }
}
