package com.samluiz.gyst.data.repository

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.samluiz.gyst.db.GystDatabase
import com.samluiz.gyst.domain.model.Category
import com.samluiz.gyst.domain.model.CategoryType
import com.samluiz.gyst.domain.model.MerchantRule
import com.samluiz.gyst.domain.model.NetWorthSnapshot
import com.samluiz.gyst.domain.model.ReserveKind
import com.samluiz.gyst.domain.model.ReserveSource
import com.samluiz.gyst.domain.model.SavingsReserve
import com.samluiz.gyst.domain.model.YearMonth
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class CoreFinanceRepositoriesTest {
    @Test
    fun merchantRuleAndNetWorthSnapshotAndReserveOwnerLabelRoundTripInSqlite() =
        runTest {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            GystDatabase.Schema.create(driver)
            val holder =
                DatabaseHolder(
                    object : SqlDriverFactory {
                        override fun createDriver() = driver
                    },
                )

            val categoryRepo = SqlCategoryRepository(holder)
            categoryRepo.upsert(Category("cat-work", "Trabalho", CategoryType.VARIABLE))

            val ruleRepo = SqlMerchantRuleRepository(holder)
            val now = Instant.parse("2026-12-10T12:00:00Z")
            val rule =
                MerchantRule(
                    id = "rule-1",
                    keyword = "uber corp",
                    categoryId = "cat-work",
                    customLabel = "Uber Trabalho",
                    ignoreTransaction = false,
                    ownerLabel = "Ana",
                    active = true,
                    createdAt = now,
                )
            ruleRepo.upsert(rule)
            assertEquals(listOf(rule), ruleRepo.list())
            assertEquals(listOf(rule), ruleRepo.listActive())

            ruleRepo.upsert(rule.copy(active = false))
            assertEquals(1, ruleRepo.list().size)
            assertEquals(0, ruleRepo.listActive().size)

            ruleRepo.delete("rule-1")
            assertEquals(emptyList(), ruleRepo.list())

            val snapshotRepo = SqlNetWorthSnapshotRepository(holder)
            val snap =
                NetWorthSnapshot(
                    yearMonth = YearMonth(2026, 12),
                    totalReservesCents = 1_500_000L,
                    totalBankBalanceCents = 200_000L,
                    remainingInstallmentsCents = 300_000L,
                    netWorthCents = 1_400_000L,
                    capturedAt = now,
                )
            snapshotRepo.upsert(snap)
            assertEquals(snap, snapshotRepo.getByYearMonth(YearMonth(2026, 12)))
            assertEquals(listOf(snap), snapshotRepo.list())
            snapshotRepo.delete(YearMonth(2026, 12))
            assertNull(snapshotRepo.getByYearMonth(YearMonth(2026, 12)))

            val savingsRepo = SqlSavingsRepository(holder)
            val reserve =
                SavingsReserve(
                    id = "res-ana",
                    name = "Reserva Ana",
                    kind = ReserveKind.PARTNER,
                    source = ReserveSource.MANUAL,
                    balanceCents = 450_000L,
                    ownerLabel = "Ana",
                    updatedAt = now,
                )
            savingsRepo.upsertReserve(reserve)
            val loaded = savingsRepo.listReserves().single()
            assertNotNull(loaded)
            assertEquals("Ana", loaded.ownerLabel)

            driver.close()
        }
}
