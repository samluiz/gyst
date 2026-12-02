package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.YearMonth
import com.samluiz.gyst.domain.model.normalizeTransactionText
import com.samluiz.gyst.domain.repository.BudgetRepository
import com.samluiz.gyst.domain.repository.CategoryRepository
import com.samluiz.gyst.domain.repository.SettingsRepository
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Canonical default category catalog with bilingual labels (PT/EN) and synonym detection so
 * upgrades add missing categories without duplicating existing user-created equivalents
 * (e.g., an existing `Comida` category satisfies `Alimentação`).
 */
object DefaultCategoryCatalog {
    data class Template(
        val id: String,
        val ptName: String,
        val enName: String,
        val type: CategoryType,
        val synonyms: Set<String>,
    ) {
        fun localizedName(languageCode: String): String = if (languageCode.lowercase().startsWith("en")) enName else ptName

        fun toCategory(languageCode: String): Category =
            Category(
                id = id,
                name = localizedName(languageCode),
                type = type,
            )
    }

    val templates: List<Template> =
        listOf(
            Template(
                id = "cat_moradia",
                ptName = "Moradia",
                enName = "Housing",
                type = CategoryType.ESSENTIAL,
                synonyms = setOf("moradia", "casa", "aluguel", "housing", "home", "utilities"),
            ),
            Template(
                id = "cat_mercado",
                ptName = "Mercado",
                enName = "Groceries",
                type = CategoryType.ESSENTIAL,
                synonyms = setOf("mercado", "supermercado", "groceries", "grocery", "supermarket"),
            ),
            Template(
                id = "cat_alimentacao",
                ptName = "Alimentação",
                enName = "Food & Dining",
                type = CategoryType.VARIABLE,
                synonyms = setOf("alimentacao", "comida", "delivery", "restaurante", "lanche", "food", "dining"),
            ),
            Template(
                id = "cat_transporte",
                ptName = "Transporte",
                enName = "Transport",
                type = CategoryType.VARIABLE,
                synonyms = setOf("transporte", "carro", "combustivel", "uber", "transport", "auto"),
            ),
            Template(
                id = "cat_saude",
                ptName = "Saúde",
                enName = "Health",
                type = CategoryType.ESSENTIAL,
                synonyms = setOf("saude", "farmacia", "medico", "health", "healthcare", "pharmacy"),
            ),
            Template(
                id = "cat_assinaturas",
                ptName = "Assinaturas",
                enName = "Subscriptions",
                type = CategoryType.FIXED,
                synonyms = setOf("assinatura", "assinaturas", "streaming", "subscription", "subscriptions"),
            ),
            Template(
                id = "cat_vestuario",
                ptName = "Vestuário",
                enName = "Clothing",
                type = CategoryType.VARIABLE,
                synonyms = setOf("vestuario", "roupa", "roupas", "beleza", "moda", "clothing", "fashion", "beauty"),
            ),
            Template(
                id = "cat_compras",
                ptName = "Compras",
                enName = "Shopping",
                type = CategoryType.VARIABLE,
                synonyms = setOf("compras", "shopping", "varejo"),
            ),
            Template(
                id = "cat_lazer",
                ptName = "Lazer",
                enName = "Leisure",
                type = CategoryType.VARIABLE,
                synonyms = setOf("lazer", "entretenimento", "viagem", "leisure", "entertainment", "travel"),
            ),
            Template(
                id = "cat_educacao",
                ptName = "Educação",
                enName = "Education",
                type = CategoryType.ESSENTIAL,
                synonyms = setOf("educacao", "curso", "cursos", "estudo", "education"),
            ),
            Template(
                id = "cat_pets",
                ptName = "Pets",
                enName = "Pets",
                type = CategoryType.VARIABLE,
                synonyms = setOf("pet", "pets", "veterinario", "animais"),
            ),
            Template(
                id = "cat_outros",
                ptName = "Outros",
                enName = "Other",
                type = CategoryType.VARIABLE,
                synonyms = setOf("outros", "outro", "other", "geral", "diversos", "variados", "sem categoria"),
            ),
            Template(
                id = "cat_reserva",
                ptName = "Reserva",
                enName = "Reserve",
                type = CategoryType.RESERVE,
                synonyms = setOf("reserva", "reservas", "investimento", "poupanca", "reserve", "savings"),
            ),
            Template(
                id = "cat_meta",
                ptName = "Meta",
                enName = "Goal",
                type = CategoryType.GOAL,
                synonyms = setOf("meta", "metas", "goal", "goals"),
            ),
        )

    fun missingRecommendedCategories(
        existing: List<Category>,
        languageCode: String = "pt",
    ): List<Category> {
        val existingIds = existing.mapTo(mutableSetOf(), Category::id)
        val existingNorms = existing.map { normalizeTransactionText(it.name) }.filter(String::isNotBlank)
        return templates.mapNotNull { template ->
            val alreadyCovered =
                template.id in existingIds ||
                    existingNorms.any { existingNorm ->
                        template.synonyms.any { syn ->
                            existingNorm == syn ||
                                " $existingNorm ".contains(" $syn ") ||
                                existingNorm.contains(syn)
                        }
                    }
            if (alreadyCovered) null else template.toCategory(languageCode)
        }
    }
}

class SeedDataInitializer(
    private val categoryRepository: CategoryRepository,
    private val settingsRepository: SettingsRepository,
    private val budgetRepository: BudgetRepository,
    private val now: () -> Instant = { Clock.System.now() },
) {
    suspend fun ensureSeedData() {
        val language = settingsRepository.getString("app.language") ?: "pt"
        val seeded = settingsRepository.getString("seeded") == "true"
        if (!seeded) {
            val existing = categoryRepository.list()
            val toInsert = DefaultCategoryCatalog.missingRecommendedCategories(existing, language)
            toInsert.forEach { categoryRepository.upsert(it) }

            val now = now().toLocalDateTime(TimeZone.currentSystemDefault()).date
            val ym = YearMonth.fromDate(now)
            budgetRepository.createOrUpdateMonth(ym, 0)

            settingsRepository.setString("seeded", "true")
            settingsRepository.setString(KEY_CATEGORY_CATALOG_VERSION, CATEGORY_CATALOG_VERSION)
            return
        }

        if (settingsRepository.getString(KEY_CATEGORY_CATALOG_VERSION) != CATEGORY_CATALOG_VERSION) {
            val existing = categoryRepository.list()
            val missing = DefaultCategoryCatalog.missingRecommendedCategories(existing, language)
            missing.forEach { categoryRepository.upsert(it) }
            settingsRepository.setString(KEY_CATEGORY_CATALOG_VERSION, CATEGORY_CATALOG_VERSION)
            settingsRepository.setString(KEY_PENDING_FALLBACK_RECLASSIFY, "true")
        }
    }

    companion object {
        const val KEY_CATEGORY_CATALOG_VERSION = "categories.catalog_version"
        const val CATEGORY_CATALOG_VERSION = "2"
        const val KEY_PENDING_FALLBACK_RECLASSIFY = "categories.pending_fallback_reclassify_v2"
    }
}
