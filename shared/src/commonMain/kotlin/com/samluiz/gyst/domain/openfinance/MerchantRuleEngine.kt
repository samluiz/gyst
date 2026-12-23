package com.samluiz.gyst.domain.openfinance

import com.samluiz.gyst.domain.model.MerchantRule
import com.samluiz.gyst.domain.model.normalizeTransactionText

/**
 * Pure, deterministic rule engine for applying user-defined [MerchantRule] overrides before
 * [BrazilianMerchantBrain] runs. Matches case-insensitively on normalized text with
 * longest-keyword-first priority.
 */
object MerchantRuleEngine {
    fun applyRules(
        description: String,
        rules: List<MerchantRule>,
    ): MerchantRule? {
        val normalizedDescription = normalizeTransactionText(description)
        if (normalizedDescription.isBlank() || rules.isEmpty()) return null

        return rules
            .asSequence()
            .filter { it.active }
            .mapNotNull { rule ->
                val normalizedKeyword = normalizeTransactionText(rule.keyword)
                if (normalizedKeyword.isBlank()) {
                    null
                } else if (normalizedDescription.contains(normalizedKeyword)) {
                    rule to normalizedKeyword.length
                } else {
                    null
                }
            }
            .sortedWith(
                compareByDescending<Pair<MerchantRule, Int>> { it.second }
                    .thenByDescending { it.first.createdAt }
                    .thenBy { it.first.id },
            )
            .firstOrNull()
            ?.first
    }

    /**
     * Evaluates [rules] against multiple candidate text fields (e.g. raw description, cleaned
     * display description, merchant name, counterparty name) and returns the highest-priority
     * matching rule (longest normalized keyword first across all candidates).
     */
    fun applyRulesToCandidates(
        candidates: List<String?>,
        rules: List<MerchantRule>,
    ): MerchantRule? {
        val combined =
            candidates
                .mapNotNull { it?.trim()?.takeIf(String::isNotBlank) }
                .joinToString(" ")
        return applyRules(combined, rules)
    }
}
