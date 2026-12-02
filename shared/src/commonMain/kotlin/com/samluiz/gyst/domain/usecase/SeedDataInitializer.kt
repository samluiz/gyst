package com.samluiz.gyst.domain.usecase

import com.samluiz.gyst.domain.model.*
import com.samluiz.gyst.domain.repository.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

class SeedDataInitializer(
    private val categoryRepository: CategoryRepository,
    private val settingsRepository: SettingsRepository,
    private val budgetRepository: BudgetRepository,
    private val now: () -> Instant = { Clock.System.now() },
) {
    suspend fun ensureSeedData() {
        val seeded = settingsRepository.getString("seeded") == "true"
        if (seeded) return

        val categories =
            listOf(
                Category(id("cat"), "Moradia", CategoryType.ESSENTIAL),
                Category(id("cat"), "Mercado", CategoryType.ESSENTIAL),
                Category(id("cat"), "Transporte", CategoryType.VARIABLE),
                Category(id("cat"), "Assinaturas", CategoryType.FIXED),
                Category(id("cat"), "Reserva", CategoryType.RESERVE),
                Category(id("cat"), "Meta", CategoryType.GOAL),
            )
        categories.forEach { categoryRepository.upsert(it) }

        val now = now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val ym = YearMonth.fromDate(now)
        budgetRepository.createOrUpdateMonth(ym, 0)

        settingsRepository.setString("seeded", "true")
    }
}
