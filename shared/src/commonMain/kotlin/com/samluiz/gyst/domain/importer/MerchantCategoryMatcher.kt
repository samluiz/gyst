package com.samluiz.gyst.domain.importer

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.Expense
import com.samluiz.gyst.domain.model.displayDescription
import com.samluiz.gyst.domain.model.inferExpenseCategory
import com.samluiz.gyst.domain.model.normalizeTransactionText

/**
 * Matches a transaction description to a category using past user-categorized expenses first,
 * then falls back to deterministic keyword inference.
 */
class MerchantCategoryMatcher(
    recentExpenses: List<Expense>,
    private val categories: List<Category>,
) {
    private val validCategoryIds = categories.mapTo(mutableSetOf(), Category::id)
    private val exactHistory: Map<String, String>
    private val tokenHistory: List<Pair<Set<String>, String>>

    init {
        val grouped =
            recentExpenses
                .filter { it.categoryId in validCategoryIds }
                .mapNotNull { expense ->
                    val desc = expense.displayDescription()?.let(::normalizeTransactionText)
                    if (desc.isNullOrBlank()) null else desc to expense.categoryId
                }
        exactHistory =
            grouped
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, ids) -> ids.groupingBy { it }.eachCount().maxBy { it.value }.key }
        tokenHistory =
            exactHistory.entries.mapNotNull { (desc, catId) ->
                val tokens = significantTokens(desc)
                if (tokens.isEmpty()) null else tokens to catId
            }
    }

    fun matchCategoryId(
        description: String?,
        supportingText: String? = null,
        suggestedName: String? = null,
    ): String? {
        val normalized = description?.let(::normalizeTransactionText).orEmpty()
        if (normalized.isNotBlank()) {
            exactHistory[normalized]?.let { return it }
            val queryTokens = significantTokens(normalized)
            if (queryTokens.isNotEmpty()) {
                val best =
                    tokenHistory
                        .map { (tokens, categoryId) ->
                            val overlap = queryTokens.intersect(tokens).size
                            Triple(overlap, tokens.size, categoryId)
                        }
                        .filter { (overlap, size, _) -> overlap >= 2 || (overlap == 1 && size == 1) }
                        .maxByOrNull { it.first }
                if (best != null) return best.third
            }
        }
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
