package com.samluiz.gyst.domain.model

import kotlin.time.Instant

enum class ReserveKind {
    INVESTMENT,
    PIGGY_BANK,
    CASH,
    PARTNER,
    OTHER,
}

enum class ReserveSource {
    MANUAL,
    OPEN_FINANCE_ACCOUNT,
    OPEN_FINANCE_INVESTMENT,
}

/**
 * A tracked pool of saved money — either auto-synced from Open Finance (investments, CDBs,
 * savings accounts, Nubank caixinhas) or manually entered (wife/partner reserves, physical cash,
 * external brokerages). All balances are strictly in [Long] cents.
 */
data class SavingsReserve(
    val id: String,
    val name: String,
    val kind: ReserveKind,
    val source: ReserveSource,
    val balanceCents: Long,
    val institutionName: String? = null,
    val externalId: String? = null,
    val linkedGoalId: String? = null,
    val note: String? = null,
    val ownerLabel: String? = null,
    val updatedAt: Instant,
    val active: Boolean = true,
)

enum class GoalCategory {
    EMERGENCY_FUND,
    CAR,
    HOME,
    TECH_PC,
    GAMING,
    TRAVEL,
    EDUCATION,
    RETIREMENT,
    CUSTOM,
}

/**
 * A financial goal with a target amount, optional target date, optional manually-allocated balance
 * (in addition to linked [SavingsReserve]s), and a dedicated monthly budget allocation percentage
 * expressed in integer basis points (`0..10000`, e.g., `1000` = `10.0%`).
 */
data class SavingsGoal(
    val id: String,
    val name: String,
    val category: GoalCategory,
    val targetAmountCents: Long,
    val allocatedCents: Long = 0L,
    val monthlyAllocationPercentBps: Int = 0,
    val targetMonth: YearMonth? = null,
    val priority: Int = 1,
    val active: Boolean = true,
    val createdAt: Instant,
) {
    /** Integer basis-points percentage formatted as clean whole or tenth percent (e.g. 10 -> "10%"). */
    val monthlyAllocationPercentWhole: Double
        get() = monthlyAllocationPercentBps / 100.0
}
